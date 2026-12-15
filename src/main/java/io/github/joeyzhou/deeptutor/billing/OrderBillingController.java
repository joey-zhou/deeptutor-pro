package io.github.joeyzhou.deeptutor.billing;

import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/billing")
public class OrderBillingController {

    private final AcademicAccessGuard accessGuard;
    private final OrderBillingService orderBillingService;

    public OrderBillingController(AcademicAccessGuard accessGuard, OrderBillingService orderBillingService) {
        this.accessGuard = accessGuard;
        this.orderBillingService = orderBillingService;
    }

    @GetMapping("/packages")
    public ApiResponse<List<QuotaPackageEntity>> listPackages() {
        return ApiResponse.ok(orderBillingService.listPackages(accessGuard.currentUser()));
    }

    @PostMapping("/packages")
    public ApiResponse<QuotaPackageEntity> createPackage(@Valid @RequestBody CreatePackageRequest request) {
        return ApiResponse.ok(orderBillingService.createPackage(
                accessGuard.currentUser(),
                request.code(),
                request.name(),
                request.description(),
                request.priceCents(),
                request.creditGrantCents(),
                request.voiceMinutesGrant(),
                request.durationDays()
        ));
    }

    @PostMapping("/orders")
    public ApiResponse<OrderBillingService.OrderCreateResult> createOrder(@Valid @RequestBody CreateOrderRequest request) {
        return ApiResponse.ok(orderBillingService.createOrder(
                accessGuard.currentUser(), request.packageId(), request.provider()));
    }

    @GetMapping("/orders")
    public ApiResponse<List<BillingOrderEntity>> listOrders() {
        return ApiResponse.ok(orderBillingService.listOrders(accessGuard.currentUser()));
    }

    @PostMapping("/wechat/notify")
    public ApiResponse<OrderBillingService.PayNotifyResult> wechatNotify(
            @RequestHeader(value = "X-Wechat-Signature", required = false) String signature,
            @Valid @RequestBody WechatNotifyRequest request) {
        return ApiResponse.ok(orderBillingService.handleWechatPayNotify(
                request.outTradeNo(), request.providerTradeNo(), request.amountCents(), signature));
    }

    public record CreatePackageRequest(
            @NotBlank String code,
            @NotBlank String name,
            String description,
            @Min(1) long priceCents,
            @Min(1) long creditGrantCents,
            @Min(0) int voiceMinutesGrant,
            @Min(1) int durationDays) {
    }

    public record CreateOrderRequest(
            @NotNull Long packageId,
            String provider) {
    }

    public record WechatNotifyRequest(
            @NotBlank String outTradeNo,
            @NotBlank String providerTradeNo,
            @Min(1) long amountCents) {
    }
}
