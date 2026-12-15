package io.github.joeyzhou.deeptutor.analytics;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.academic.ClassMemberEntity;
import io.github.joeyzhou.deeptutor.academic.ClassMemberMapper;
import io.github.joeyzhou.deeptutor.academic.ClassroomEntity;
import io.github.joeyzhou.deeptutor.academic.InstitutionEntity;
import io.github.joeyzhou.deeptutor.academic.InstitutionMapper;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 机构学情聚合与精确计费账本服务：统一使用 BigDecimal 四位小数结算 Token 与语音分钟费用。
 */
@Service
public class UsageBillingService {

    private static final BigDecimal ONE_THOUSAND = new BigDecimal("1000");
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("MM/dd");

    private final StudyUsageMapper studyUsageMapper;
    private final KnowledgeGapMapper knowledgeGapMapper;
    private final InstitutionMapper institutionMapper;
    private final ClassMemberMapper classMemberMapper;
    private final AcademicAccessGuard accessGuard;
    private final DeepTutorProperties properties;
    private final Clock clock;

    public UsageBillingService(
            StudyUsageMapper studyUsageMapper,
            KnowledgeGapMapper knowledgeGapMapper,
            InstitutionMapper institutionMapper,
            ClassMemberMapper classMemberMapper,
            AcademicAccessGuard accessGuard,
            DeepTutorProperties properties,
            Clock clock) {
        this.studyUsageMapper = studyUsageMapper;
        this.knowledgeGapMapper = knowledgeGapMapper;
        this.institutionMapper = institutionMapper;
        this.classMemberMapper = classMemberMapper;
        this.accessGuard = accessGuard;
        this.properties = properties;
        this.clock = clock;
    }

    public BigDecimal calculateCostCents(long promptTokens, long completionTokens, BigDecimal voiceMinutes) {
        long totalTokens = Math.max(0L, promptTokens) + Math.max(0L, completionTokens);
        BigDecimal safeVoice = voiceMinutes == null ? BigDecimal.ZERO : voiceMinutes.max(BigDecimal.ZERO);
        BigDecimal tokenCost = BigDecimal.valueOf(totalTokens)
                .divide(ONE_THOUSAND, 6, RoundingMode.HALF_UP)
                .multiply(properties.getBilling().getCentsPer1kTokens());
        BigDecimal voiceCost = safeVoice.multiply(properties.getBilling().getCentsPerVoiceMinute());
        return tokenCost.add(voiceCost).setScale(4, RoundingMode.HALF_UP);
    }

    public StudyUsageEntity getDailyUsage(Long institutionId, Long studentId, LocalDate usageDate) {
        StudyUsageEntity existing = studyUsageMapper.selectOne(new LambdaQueryWrapper<StudyUsageEntity>()
                .eq(StudyUsageEntity::getInstitutionId, institutionId)
                .eq(StudyUsageEntity::getStudentId, studentId)
                .eq(StudyUsageEntity::getUsageDate, usageDate));
        if (existing != null) {
            return existing;
        }
        StudyUsageEntity zero = new StudyUsageEntity();
        zero.setInstitutionId(institutionId);
        zero.setStudentId(studentId);
        zero.setUsageDate(usageDate);
        zero.setStudyMinutes(0);
        zero.setTurnCount(0);
        zero.setVoiceMinutes(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        zero.setPromptTokens(0L);
        zero.setCompletionTokens(0L);
        zero.setCostCents(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
        return zero;
    }

    @Transactional
    public StudyUsageEntity recordUsage(
            Long institutionId,
            Long classroomId,
            Long studentId,
            LocalDate usageDate,
            int addedMinutes,
            int addedTurns,
            long promptTokens,
            long completionTokens,
            BigDecimal voiceMinutes) {
        BigDecimal safeVoice = voiceMinutes == null ? BigDecimal.ZERO : voiceMinutes.max(BigDecimal.ZERO);
        BigDecimal addedCost = calculateCostCents(promptTokens, completionTokens, safeVoice);

        StudyUsageEntity existing = studyUsageMapper.selectOne(new LambdaQueryWrapper<StudyUsageEntity>()
                .eq(StudyUsageEntity::getInstitutionId, institutionId)
                .eq(StudyUsageEntity::getStudentId, studentId)
                .eq(StudyUsageEntity::getUsageDate, usageDate));
        if (existing == null) {
            StudyUsageEntity created = new StudyUsageEntity();
            created.setInstitutionId(institutionId);
            created.setClassroomId(classroomId);
            created.setStudentId(studentId);
            created.setUsageDate(usageDate);
            created.setStudyMinutes(Math.max(0, addedMinutes));
            created.setTurnCount(Math.max(0, addedTurns));
            created.setVoiceMinutes(safeVoice.setScale(2, RoundingMode.HALF_UP));
            created.setPromptTokens(Math.max(0L, promptTokens));
            created.setCompletionTokens(Math.max(0L, completionTokens));
            created.setCostCents(addedCost);
            created.setUpdatedAt(LocalDateTime.now(clock));
            studyUsageMapper.insert(created);
            deductInstitutionCredit(institutionId, addedCost);
            return created;
        }

        existing.setClassroomId(classroomId != null ? classroomId : existing.getClassroomId());
        existing.setStudyMinutes(existing.getStudyMinutes() + Math.max(0, addedMinutes));
        existing.setTurnCount(existing.getTurnCount() + Math.max(0, addedTurns));
        existing.setVoiceMinutes(existing.getVoiceMinutes().add(safeVoice).setScale(2, RoundingMode.HALF_UP));
        existing.setPromptTokens(existing.getPromptTokens() + Math.max(0L, promptTokens));
        existing.setCompletionTokens(existing.getCompletionTokens() + Math.max(0L, completionTokens));
        existing.setCostCents(existing.getCostCents().add(addedCost).setScale(4, RoundingMode.HALF_UP));
        existing.setUpdatedAt(LocalDateTime.now(clock));
        studyUsageMapper.updateById(existing);
        deductInstitutionCredit(institutionId, addedCost);
        return existing;
    }

    @Transactional
    public void recordKnowledgeGap(Long institutionId, Long classroomId, Long coursewareId, String rawTopic) {
        if (classroomId == null || rawTopic == null || rawTopic.isBlank()) {
            return;
        }
        String topic = rawTopic.strip();
        if (topic.length() > 80) {
            topic = topic.substring(0, 80);
        }
        KnowledgeGapEntity existing = knowledgeGapMapper.selectOne(new LambdaQueryWrapper<KnowledgeGapEntity>()
                .eq(KnowledgeGapEntity::getInstitutionId, institutionId)
                .eq(KnowledgeGapEntity::getClassroomId, classroomId)
                .eq(KnowledgeGapEntity::getTopicName, topic));
        LocalDateTime now = LocalDateTime.now(clock);
        if (existing == null) {
            KnowledgeGapEntity gap = new KnowledgeGapEntity();
            gap.setInstitutionId(institutionId);
            gap.setClassroomId(classroomId);
            gap.setCoursewareId(coursewareId);
            gap.setTopicName(topic);
            gap.setQuestionCount(1);
            gap.setMissCount(1);
            gap.setMasteryScore(new BigDecimal("62.00"));
            gap.setLastSeenAt(now);
            knowledgeGapMapper.insert(gap);
            return;
        }
        int questions = existing.getQuestionCount() + 1;
        int misses = existing.getMissCount() + 1;
        // 同一知识点被重复追问说明薄弱度上升，掌握度按平滑曲线下调并保底 15 分
        BigDecimal nextMastery = BigDecimal.valueOf(Math.max(15.0, 72.0 - misses * 6.5))
                .setScale(2, RoundingMode.HALF_UP);
        existing.setQuestionCount(questions);
        existing.setMissCount(misses);
        existing.setMasteryScore(nextMastery);
        existing.setCoursewareId(coursewareId != null ? coursewareId : existing.getCoursewareId());
        existing.setLastSeenAt(now);
        knowledgeGapMapper.updateById(existing);
    }

    public InstitutionUsageSummary getInstitutionSummary(AuthUser actor) {
        accessGuard.requireInstructorOrAdmin(actor);
        InstitutionEntity inst = institutionMapper.selectById(actor.institutionId());
        List<StudyUsageEntity> all = studyUsageMapper.selectList(new LambdaQueryWrapper<StudyUsageEntity>()
                .eq(StudyUsageEntity::getInstitutionId, actor.institutionId()));

        int totalMinutes = 0;
        int totalTurns = 0;
        long totalTokens = 0L;
        BigDecimal totalVoiceMinutes = BigDecimal.ZERO;
        BigDecimal totalCostCents = BigDecimal.ZERO;
        for (StudyUsageEntity item : all) {
            totalMinutes += item.getStudyMinutes();
            totalTurns += item.getTurnCount();
            totalTokens += item.getPromptTokens() + item.getCompletionTokens();
            totalVoiceMinutes = totalVoiceMinutes.add(item.getVoiceMinutes());
            totalCostCents = totalCostCents.add(item.getCostCents());
        }

        List<KnowledgeGapEntity> topGaps = knowledgeGapMapper.selectList(new LambdaQueryWrapper<KnowledgeGapEntity>()
                .eq(KnowledgeGapEntity::getInstitutionId, actor.institutionId())
                .orderByAsc(KnowledgeGapEntity::getMasteryScore)
                .orderByDesc(KnowledgeGapEntity::getQuestionCount)
                .last("LIMIT 10"));

        return new InstitutionUsageSummary(
                actor.institutionId(),
                inst == null ? "" : inst.getName(),
                inst == null ? 0L : inst.getCreditBalanceCents(),
                totalMinutes,
                totalTurns,
                totalTokens,
                totalVoiceMinutes.setScale(2, RoundingMode.HALF_UP),
                totalCostCents.setScale(4, RoundingMode.HALF_UP),
                topGaps
        );
    }

    public List<KnowledgeGapEntity> listClassroomGaps(AuthUser actor, Long classroomId) {
        accessGuard.requireClassroomAccess(actor, classroomId);
        return knowledgeGapMapper.selectList(new LambdaQueryWrapper<KnowledgeGapEntity>()
                .eq(KnowledgeGapEntity::getInstitutionId, actor.institutionId())
                .eq(KnowledgeGapEntity::getClassroomId, classroomId)
                .orderByAsc(KnowledgeGapEntity::getMasteryScore)
                .orderByDesc(KnowledgeGapEntity::getQuestionCount));
    }

    public ClassroomRadarView getClassroomRadar(AuthUser actor, Long classroomId) {
        ClassroomEntity classroom = accessGuard.requireClassroomAccess(actor, classroomId);
        List<KnowledgeGapEntity> gaps = knowledgeGapMapper.selectList(new LambdaQueryWrapper<KnowledgeGapEntity>()
                .eq(KnowledgeGapEntity::getInstitutionId, actor.institutionId())
                .eq(KnowledgeGapEntity::getClassroomId, classroomId)
                .orderByAsc(KnowledgeGapEntity::getMasteryScore)
                .orderByDesc(KnowledgeGapEntity::getQuestionCount)
                .last("LIMIT 8"));

        int totalQuestions = gaps.stream().mapToInt(KnowledgeGapEntity::getQuestionCount).sum();
        BigDecimal avgMastery = gaps.isEmpty()
                ? BigDecimal.ZERO
                : gaps.stream()
                .map(KnowledgeGapEntity::getMasteryScore)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(gaps.size()), 1, RoundingMode.HALF_UP);

        List<RadarAxisPoint> axes = gaps.stream().map(g -> {
            double mastery = g.getMasteryScore().doubleValue();
            String risk = mastery < 45.0 ? "HIGH" : (mastery < 68.0 ? "MEDIUM" : "LOW");
            return new RadarAxisPoint(
                    g.getId(),
                    g.getTopicName(),
                    g.getQuestionCount(),
                    g.getMissCount(),
                    g.getMasteryScore(),
                    risk
            );
        }).toList();

        return new ClassroomRadarView(
                classroom.getId(),
                classroom.getName(),
                classroom.getSubject(),
                totalQuestions,
                avgMastery,
                axes
        );
    }

    public GuardianWeeklyReport getGuardianWeeklyReport(AuthUser actor, Long targetStudentId) {
        AuthUser student = accessGuard.requireStudentDataAccess(actor, targetStudentId);
        ZoneId zone = ZoneId.of(properties.getSafety().getDefaultTimezone());
        LocalDate today = ZonedDateTime.now(clock).withZoneSameInstant(zone).toLocalDate();
        LocalDate startDay = today.minusDays(6);

        List<StudyUsageEntity> rows = studyUsageMapper.selectList(new LambdaQueryWrapper<StudyUsageEntity>()
                .eq(StudyUsageEntity::getInstitutionId, student.institutionId())
                .eq(StudyUsageEntity::getStudentId, student.userId())
                .ge(StudyUsageEntity::getUsageDate, startDay)
                .le(StudyUsageEntity::getUsageDate, today));
        Map<LocalDate, StudyUsageEntity> byDate = new HashMap<>();
        for (StudyUsageEntity row : rows) {
            byDate.put(row.getUsageDate(), row);
        }

        List<DailyStudyPoint> daily = new ArrayList<>(7);
        int totalMinutes = 0;
        int totalTurns = 0;
        int activeDays = 0;
        BigDecimal totalVoice = BigDecimal.ZERO;
        for (int i = 0; i < 7; i++) {
            LocalDate day = startDay.plusDays(i);
            StudyUsageEntity item = byDate.get(day);
            int mins = item == null ? 0 : item.getStudyMinutes();
            int turns = item == null ? 0 : item.getTurnCount();
            BigDecimal voice = item == null ? BigDecimal.ZERO : item.getVoiceMinutes();
            if (mins > 0 || turns > 0) {
                activeDays++;
            }
            totalMinutes += mins;
            totalTurns += turns;
            totalVoice = totalVoice.add(voice);
            daily.add(new DailyStudyPoint(
                    day.toString(),
                    day.format(SHORT_DATE),
                    mins,
                    turns,
                    voice.setScale(2, RoundingMode.HALF_UP)
            ));
        }

        List<Long> classIds = classMemberMapper.selectList(new LambdaQueryWrapper<ClassMemberEntity>()
                        .eq(ClassMemberEntity::getInstitutionId, student.institutionId())
                        .eq(ClassMemberEntity::getUserId, student.userId()))
                .stream()
                .map(ClassMemberEntity::getClassroomId)
                .distinct()
                .toList();
        List<KnowledgeGapEntity> weakTopics = classIds.isEmpty() ? List.of()
                : knowledgeGapMapper.selectList(new LambdaQueryWrapper<KnowledgeGapEntity>()
                .eq(KnowledgeGapEntity::getInstitutionId, student.institutionId())
                .in(KnowledgeGapEntity::getClassroomId, classIds)
                .orderByAsc(KnowledgeGapEntity::getMasteryScore)
                .orderByDesc(KnowledgeGapEntity::getQuestionCount)
                .last("LIMIT 5"));

        String advice = buildWeeklyAdvice(activeDays, totalMinutes, weakTopics);
        return new GuardianWeeklyReport(
                student.userId(),
                student.displayName(),
                student.audienceType().name(),
                startDay.toString(),
                today.toString(),
                totalMinutes,
                totalTurns,
                totalVoice.setScale(2, RoundingMode.HALF_UP),
                activeDays,
                daily,
                weakTopics,
                advice
        );
    }

    private static String buildWeeklyAdvice(int activeDays, int totalMinutes, List<KnowledgeGapEntity> weakTopics) {
        if (totalMinutes == 0) {
            return "本周尚未开始线上练习，建议每天安排 15–20 分钟结合班级教材提问巩固。";
        }
        String focus = weakTopics.isEmpty()
                ? "当前掌握节奏平稳，继续保持规律复习。"
                : "建议重点回看「" + weakTopics.getFirst().getTopicName() + "」相关例题，巩固薄弱环节。";
        return "本周累计学习 " + activeDays + " 天、共 " + totalMinutes + " 分钟。" + focus;
    }

    public StudentUsageSummary getStudentSummary(AuthUser actor, Long targetStudentId) {
        AuthUser student = accessGuard.requireStudentDataAccess(actor, targetStudentId);
        ZoneId zone = ZoneId.of(properties.getSafety().getDefaultTimezone());
        LocalDate today = ZonedDateTime.now(clock).withZoneSameInstant(zone).toLocalDate();
        StudyUsageEntity todayUsage = getDailyUsage(student.institutionId(), student.userId(), today);
        List<StudyUsageEntity> history = studyUsageMapper.selectList(new LambdaQueryWrapper<StudyUsageEntity>()
                .eq(StudyUsageEntity::getInstitutionId, student.institutionId())
                .eq(StudyUsageEntity::getStudentId, student.userId())
                .orderByDesc(StudyUsageEntity::getUsageDate)
                .last("LIMIT 7"));
        int weekMinutes = history.stream().mapToInt(StudyUsageEntity::getStudyMinutes).sum();
        int weekTurns = history.stream().mapToInt(StudyUsageEntity::getTurnCount).sum();
        return new StudentUsageSummary(
                student.userId(),
                student.displayName(),
                student.audienceType().name(),
                todayUsage.getStudyMinutes(),
                todayUsage.getTurnCount(),
                weekMinutes,
                weekTurns,
                todayUsage.getCostCents()
        );
    }

    private void deductInstitutionCredit(Long institutionId, BigDecimal addedCostCents) {
        long wholeCents = addedCostCents.setScale(0, RoundingMode.HALF_UP).longValue();
        if (wholeCents <= 0) {
            return;
        }
        InstitutionEntity inst = institutionMapper.selectById(institutionId);
        if (inst != null) {
            inst.setCreditBalanceCents(Math.max(0L, inst.getCreditBalanceCents() - wholeCents));
            institutionMapper.updateById(inst);
        }
    }

    public record InstitutionUsageSummary(
            Long institutionId,
            String institutionName,
            long creditBalanceCents,
            int totalStudyMinutes,
            int totalTurns,
            long totalTokens,
            BigDecimal totalVoiceMinutes,
            BigDecimal totalCostCents,
            List<KnowledgeGapEntity> topKnowledgeGaps) {
    }

    public record StudentUsageSummary(
            Long studentId,
            String studentName,
            String audienceType,
            int todayStudyMinutes,
            int todayTurns,
            int recent7dMinutes,
            int recent7dTurns,
            BigDecimal todayCostCents) {
    }

    public record RadarAxisPoint(
            Long id,
            String topicName,
            int questionCount,
            int missCount,
            BigDecimal masteryScore,
            String riskLevel) {
    }

    public record ClassroomRadarView(
            Long classroomId,
            String classroomName,
            String subject,
            int totalQuestions,
            BigDecimal avgMasteryScore,
            List<RadarAxisPoint> axes) {
    }

    public record DailyStudyPoint(
            String date,
            String label,
            int studyMinutes,
            int turnCount,
            BigDecimal voiceMinutes) {
    }

    public record GuardianWeeklyReport(
            Long studentId,
            String studentName,
            String audienceType,
            String periodStart,
            String periodEnd,
            int totalMinutes7d,
            int totalTurns7d,
            BigDecimal totalVoiceMinutes7d,
            int activeDays7d,
            List<DailyStudyPoint> dailyBreakdown,
            List<KnowledgeGapEntity> weakTopics,
            String weeklyAdvice) {
    }
}
