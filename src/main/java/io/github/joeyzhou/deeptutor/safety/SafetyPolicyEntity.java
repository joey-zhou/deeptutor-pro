package io.github.joeyzhou.deeptutor.safety;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

@TableName("dt_safety_policy")
public class SafetyPolicyEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long institutionId;
    private String scopeType;
    private Long scopeId;
    private Integer dailyLimitMinutes;
    private Integer dailyLimitTurns;
    private String curfewStart;
    private String curfewEnd;
    private String timezone;
    private Boolean enabled;
    private LocalDateTime updatedAt;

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

    public String getScopeType() {
        return scopeType;
    }

    public void setScopeType(String scopeType) {
        this.scopeType = scopeType;
    }

    public Long getScopeId() {
        return scopeId;
    }

    public void setScopeId(Long scopeId) {
        this.scopeId = scopeId;
    }

    public Integer getDailyLimitMinutes() {
        return dailyLimitMinutes;
    }

    public void setDailyLimitMinutes(Integer dailyLimitMinutes) {
        this.dailyLimitMinutes = dailyLimitMinutes;
    }

    public Integer getDailyLimitTurns() {
        return dailyLimitTurns;
    }

    public void setDailyLimitTurns(Integer dailyLimitTurns) {
        this.dailyLimitTurns = dailyLimitTurns;
    }

    public String getCurfewStart() {
        return curfewStart;
    }

    public void setCurfewStart(String curfewStart) {
        this.curfewStart = curfewStart;
    }

    public String getCurfewEnd() {
        return curfewEnd;
    }

    public void setCurfewEnd(String curfewEnd) {
        this.curfewEnd = curfewEnd;
    }

    public String getTimezone() {
        return timezone;
    }

    public void setTimezone(String timezone) {
        this.timezone = timezone;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
