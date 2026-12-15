package io.github.joeyzhou.deeptutor.billing;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

@TableName("dt_quota_package")
public class QuotaPackageEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long institutionId;
    private String code;
    private String name;
    private String description;
    private Long priceCents;
    private Long creditGrantCents;
    private Integer voiceMinutesGrant;
    private Integer durationDays;
    private String status;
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

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Long getPriceCents() {
        return priceCents;
    }

    public void setPriceCents(Long priceCents) {
        this.priceCents = priceCents;
    }

    public Long getCreditGrantCents() {
        return creditGrantCents;
    }

    public void setCreditGrantCents(Long creditGrantCents) {
        this.creditGrantCents = creditGrantCents;
    }

    public Integer getVoiceMinutesGrant() {
        return voiceMinutesGrant;
    }

    public void setVoiceMinutesGrant(Integer voiceMinutesGrant) {
        this.voiceMinutesGrant = voiceMinutesGrant;
    }

    public Integer getDurationDays() {
        return durationDays;
    }

    public void setDurationDays(Integer durationDays) {
        this.durationDays = durationDays;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
