package io.github.joeyzhou.deeptutor.engine;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

@TableName("dt_tutor_session_compaction")
public class SessionCompactionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long institutionId;
    private Long classroomId;
    private Long studentId;
    private Long coursewareId;
    private Long compactedThroughTurnId;
    private Integer compactedTurnCount;
    private Integer keptRecentTurns;
    private String summaryText;
    private Integer tokensBefore;
    private Integer tokensAfter;
    private Integer tokensSaved;
    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getInstitutionId() {
        return institutionId;
    }

    public void setInstitutionId(Long institutionId) {
        this.institutionId = institutionId;
    }

    public Long getClassroomId() {
        return classroomId;
    }

    public void setClassroomId(Long classroomId) {
        this.classroomId = classroomId;
    }

    public Long getStudentId() {
        return studentId;
    }

    public void setStudentId(Long studentId) {
        this.studentId = studentId;
    }

    public Long getCoursewareId() {
        return coursewareId;
    }

    public void setCoursewareId(Long coursewareId) {
        this.coursewareId = coursewareId;
    }

    public Long getCompactedThroughTurnId() {
        return compactedThroughTurnId;
    }

    public void setCompactedThroughTurnId(Long compactedThroughTurnId) {
        this.compactedThroughTurnId = compactedThroughTurnId;
    }

    public Integer getCompactedTurnCount() {
        return compactedTurnCount;
    }

    public void setCompactedTurnCount(Integer compactedTurnCount) {
        this.compactedTurnCount = compactedTurnCount;
    }

    public Integer getKeptRecentTurns() {
        return keptRecentTurns;
    }

    public void setKeptRecentTurns(Integer keptRecentTurns) {
        this.keptRecentTurns = keptRecentTurns;
    }

    public String getSummaryText() {
        return summaryText;
    }

    public void setSummaryText(String summaryText) {
        this.summaryText = summaryText;
    }

    public Integer getTokensBefore() {
        return tokensBefore;
    }

    public void setTokensBefore(Integer tokensBefore) {
        this.tokensBefore = tokensBefore;
    }

    public Integer getTokensAfter() {
        return tokensAfter;
    }

    public void setTokensAfter(Integer tokensAfter) {
        this.tokensAfter = tokensAfter;
    }

    public Integer getTokensSaved() {
        return tokensSaved;
    }

    public void setTokensSaved(Integer tokensSaved) {
        this.tokensSaved = tokensSaved;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
