package io.github.joeyzhou.deeptutor.academic;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

@TableName("dt_institution")
public class InstitutionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String code;
    private String name;
    private Integer defaultChildDailyMinutes;
    private String defaultCurfewStart;
    private String defaultCurfewEnd;
    private Long creditBalanceCents;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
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

    public Integer getDefaultChildDailyMinutes() {
        return defaultChildDailyMinutes;
    }

    public void setDefaultChildDailyMinutes(Integer defaultChildDailyMinutes) {
        this.defaultChildDailyMinutes = defaultChildDailyMinutes;
    }

    public String getDefaultCurfewStart() {
        return defaultCurfewStart;
    }

    public void setDefaultCurfewStart(String defaultCurfewStart) {
        this.defaultCurfewStart = defaultCurfewStart;
    }

    public String getDefaultCurfewEnd() {
        return defaultCurfewEnd;
    }

    public void setDefaultCurfewEnd(String defaultCurfewEnd) {
        this.defaultCurfewEnd = defaultCurfewEnd;
    }

    public Long getCreditBalanceCents() {
        return creditBalanceCents;
    }

    public void setCreditBalanceCents(Long creditBalanceCents) {
        this.creditBalanceCents = creditBalanceCents;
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

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
