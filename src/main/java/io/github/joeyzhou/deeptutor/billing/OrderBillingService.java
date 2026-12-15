package io.github.joeyzhou.deeptutor.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.academic.InstitutionEntity;
import io.github.joeyzhou.deeptutor.academic.InstitutionMapper;
import io.github.joeyzhou.deeptutor.academic.RoleType;
import io.github.joeyzhou.deeptutor.common.BizException;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * 可插拔课时包/月卡订单与微信支付幂等回调服务：
 * 回调验签使用 HMAC-SHA256 常量时间比对，入账通过条件状态迁移（PENDING -> PAID）保证并发重放不重复加款。
 */
@Service
public class OrderBillingService {

    private static final DateTimeFormatter ORDER_TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final QuotaPackageMapper packageMapper;
    private final BillingOrderMapper orderMapper;
    private final InstitutionMapper institutionMapper;
    private final AcademicAccessGuard accessGuard;
    private final DeepTutorProperties properties;
    private final Clock clock;

    public OrderBillingService(
            QuotaPackageMapper packageMapper,
            BillingOrderMapper orderMapper,
            InstitutionMapper institutionMapper,
            AcademicAccessGuard accessGuard,
            DeepTutorProperties properties,
            Clock clock) {
        this.packageMapper = packageMapper;
        this.orderMapper = orderMapper;
        this.institutionMapper = institutionMapper;
        this.accessGuard = accessGuard;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public List<QuotaPackageEntity> listPackages(AuthUser actor) {
        List<QuotaPackageEntity> existing = packageMapper.selectList(new LambdaQueryWrapper<QuotaPackageEntity>()
                .eq(QuotaPackageEntity::getInstitutionId, actor.institutionId())
                .eq(QuotaPackageEntity::getStatus, "ACTIVE")
                .orderByAsc(QuotaPackageEntity::getPriceCents));
        if (!existing.isEmpty()) {
            return existing;
        }
        return seedDefaultPackages(actor.institutionId());
    }

    @Transactional
    public QuotaPackageEntity createPackage(
            AuthUser actor,
            String code,
            String name,
            String description,
            long priceCents,
            long creditGrantCents,
            int voiceMinutesGrant,
            int durationDays) {
        if (actor.role() != RoleType.INSTITUTION_ADMIN) {
            throw BizException.forbidden("ADMIN_ONLY", "仅机构管理员可维护课时包目录");
        }
        QuotaPackageEntity pkg = new QuotaPackageEntity();
        pkg.setInstitutionId(actor.institutionId());
        pkg.setCode(code.trim().toUpperCase());
        pkg.setName(name.trim());
        pkg.setDescription(description == null ? "" : description.trim());
        pkg.setPriceCents(priceCents);
        pkg.setCreditGrantCents(creditGrantCents);
        pkg.setVoiceMinutesGrant(voiceMinutesGrant);
        pkg.setDurationDays(durationDays);
        pkg.setStatus("ACTIVE");
        pkg.setCreatedAt(LocalDateTime.now(clock));
        packageMapper.insert(pkg);
        return pkg;
    }

    @Transactional
    public OrderCreateResult createOrder(AuthUser actor, Long packageId, String provider) {
        QuotaPackageEntity pkg = packageMapper.selectById(packageId);
        if (pkg == null || !"ACTIVE".equals(pkg.getStatus())) {
            throw BizException.notFound("PACKAGE_NOT_FOUND", "课时包不存在或已下架");
        }
        accessGuard.requireInstitutionMatch(actor, pkg.getInstitutionId());

        String outTradeNo = generateOutTradeNo();
        LocalDateTime now = LocalDateTime.now(clock);
        BillingOrderEntity order = new BillingOrderEntity();
        order.setInstitutionId(actor.institutionId());
        order.setBuyerUserId(actor.userId());
        order.setPackageId(pkg.getId());
        order.setOutTradeNo(outTradeNo);
        order.setProvider(provider == null || provider.isBlank() ? "WECHAT_PAY" : provider.trim().toUpperCase());
        order.setAmountCents(pkg.getPriceCents());
        order.setCreditGrantCents(pkg.getCreditGrantCents());
        order.setStatus("PENDING");
        order.setCreatedAt(now);
        order.setUpdatedAt(now);
        orderMapper.insert(order);

        String prepayId = "wx_prepay_" + outTradeNo;
        return new OrderCreateResult(
                order.getId(),
                outTradeNo,
                pkg.getName(),
                order.getAmountCents(),
                order.getCreditGrantCents(),
                order.getStatus(),
                prepayId
        );
    }

    @Transactional
    public PayNotifyResult handleWechatPayNotify(
            String outTradeNo,
            String providerTradeNo,
            long amountCents,
            String signatureHeader) {
        String expectedSig = signNotifyPayload(outTradeNo, providerTradeNo, amountCents);
        if (signatureHeader == null || !MessageDigest.isEqual(
                expectedSig.getBytes(StandardCharsets.UTF_8),
                signatureHeader.trim().getBytes(StandardCharsets.UTF_8))) {
            throw BizException.forbidden("INVALID_PAY_SIGNATURE", "支付回调验签失败");
        }

        BillingOrderEntity order = orderMapper.selectOne(new LambdaQueryWrapper<BillingOrderEntity>()
                .eq(BillingOrderEntity::getOutTradeNo, outTradeNo));
        if (order == null) {
            throw BizException.notFound("ORDER_NOT_FOUND", "商户订单不存在");
        }
        if (!Objects.equals(order.getAmountCents(), amountCents)) {
            throw BizException.badRequest("ORDER_AMOUNT_MISMATCH", "回调金额与订单金额不一致");
        }
        if ("PAID".equals(order.getStatus())) {
            return new PayNotifyResult(outTradeNo, "PAID", true, readInstitutionBalance(order.getInstitutionId()));
        }

        LocalDateTime now = LocalDateTime.now(clock);
        // 条件更新确保高并发重复回调仅首次成功入账
        int updated = orderMapper.update(null, new LambdaUpdateWrapper<BillingOrderEntity>()
                .eq(BillingOrderEntity::getId, order.getId())
                .eq(BillingOrderEntity::getStatus, "PENDING")
                .set(BillingOrderEntity::getStatus, "PAID")
                .set(BillingOrderEntity::getProviderTradeNo, providerTradeNo)
                .set(BillingOrderEntity::getPaidAt, now)
                .set(BillingOrderEntity::getUpdatedAt, now));
        if (updated == 0) {
            return new PayNotifyResult(outTradeNo, "PAID", true, readInstitutionBalance(order.getInstitutionId()));
        }

        InstitutionEntity inst = institutionMapper.selectById(order.getInstitutionId());
        long nextBalance = 0L;
        if (inst != null) {
            nextBalance = inst.getCreditBalanceCents() + order.getCreditGrantCents();
            inst.setCreditBalanceCents(nextBalance);
            institutionMapper.updateById(inst);
        }
        return new PayNotifyResult(outTradeNo, "PAID", false, nextBalance);
    }

    public List<BillingOrderEntity> listOrders(AuthUser actor) {
        LambdaQueryWrapper<BillingOrderEntity> wrapper = new LambdaQueryWrapper<BillingOrderEntity>()
                .eq(BillingOrderEntity::getInstitutionId, actor.institutionId())
                .orderByDesc(BillingOrderEntity::getId);
        if (actor.role() != RoleType.INSTITUTION_ADMIN) {
            wrapper.eq(BillingOrderEntity::getBuyerUserId, actor.userId());
        }
        return orderMapper.selectList(wrapper);
    }

    public String signNotifyPayload(String outTradeNo, String providerTradeNo, long amountCents) {
        String canonical = outTradeNo + "|" + providerTradeNo + "|" + amountCents;
        return hmacSha256Hex(canonical, properties.getWechat().getNotifySecret());
    }

    private List<QuotaPackageEntity> seedDefaultPackages(Long institutionId) {
        LocalDateTime now = LocalDateTime.now(clock);
        List<QuotaPackageEntity> defaults = List.of(
                buildPkg(institutionId, "TRIAL_10", "体验课时包", "适合新生体验语音讲题与教材原文定位", 990L, 1200L, 30, 30, now),
                buildPkg(institutionId, "MONTH_PRO", "学期语音月卡", "含 180 分钟全双工语音私教与家长周报", 4900L, 6000L, 180, 30, now),
                buildPkg(institutionId, "CLASS_BULK", "机构大班课时包", "面向大班课统一采购的机构共享算力额度", 29900L, 36000L, 1200, 90, now)
        );
        for (QuotaPackageEntity pkg : defaults) {
            packageMapper.insert(pkg);
        }
        return defaults;
    }

    private static QuotaPackageEntity buildPkg(
            Long instId,
            String code,
            String name,
            String desc,
            long priceCents,
            long grantCents,
            int voiceMinutes,
            int durationDays,
            LocalDateTime now) {
        QuotaPackageEntity pkg = new QuotaPackageEntity();
        pkg.setInstitutionId(instId);
        pkg.setCode(code);
        pkg.setName(name);
        pkg.setDescription(desc);
        pkg.setPriceCents(priceCents);
        pkg.setCreditGrantCents(grantCents);
        pkg.setVoiceMinutesGrant(voiceMinutes);
        pkg.setDurationDays(durationDays);
        pkg.setStatus("ACTIVE");
        pkg.setCreatedAt(now);
        return pkg;
    }

    private long readInstitutionBalance(Long institutionId) {
        InstitutionEntity inst = institutionMapper.selectById(institutionId);
        return inst == null ? 0L : inst.getCreditBalanceCents();
    }

    private String generateOutTradeNo() {
        int rand = 100000 + RANDOM.nextInt(900000);
        return "DT" + LocalDateTime.now(clock).format(ORDER_TS) + rand;
    }

    private static String hmacSha256Hex(String message, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", ex);
        }
    }

    public record OrderCreateResult(
            Long orderId,
            String outTradeNo,
            String packageName,
            long amountCents,
            long creditGrantCents,
            String status,
            String prepayId) {
    }

    public record PayNotifyResult(
            String outTradeNo,
            String status,
            boolean alreadyProcessed,
            long institutionBalanceCents) {
    }
}
