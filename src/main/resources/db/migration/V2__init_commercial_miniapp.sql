-- WeChat Mini Program bindings, pluggable quota packages, idempotent billing orders, and pedagogical error diagnosis.

CREATE TABLE dt_wechat_binding (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    open_id VARCHAR(128) NOT NULL,
    union_id VARCHAR(128),
    subscribe_weekly_report BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dt_wechat_inst_openid UNIQUE (institution_id, open_id),
    CONSTRAINT uk_dt_wechat_user UNIQUE (user_id),
    CONSTRAINT fk_dt_wechat_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_wechat_user FOREIGN KEY (user_id) REFERENCES dt_user(id)
);

CREATE TABLE dt_quota_package (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    code VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    description VARCHAR(255) NOT NULL DEFAULT '',
    price_cents BIGINT NOT NULL,
    credit_grant_cents BIGINT NOT NULL,
    voice_minutes_grant INT NOT NULL DEFAULT 0,
    duration_days INT NOT NULL DEFAULT 30,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dt_quota_pkg UNIQUE (institution_id, code),
    CONSTRAINT fk_dt_quota_pkg_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id)
);

CREATE TABLE dt_billing_order (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    buyer_user_id BIGINT NOT NULL,
    package_id BIGINT NOT NULL,
    out_trade_no VARCHAR(64) NOT NULL,
    provider VARCHAR(32) NOT NULL DEFAULT 'WECHAT_PAY',
    provider_trade_no VARCHAR(128),
    amount_cents BIGINT NOT NULL,
    credit_grant_cents BIGINT NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    paid_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dt_billing_out_trade_no UNIQUE (out_trade_no),
    CONSTRAINT fk_dt_order_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_order_buyer FOREIGN KEY (buyer_user_id) REFERENCES dt_user(id),
    CONSTRAINT fk_dt_order_pkg FOREIGN KEY (package_id) REFERENCES dt_quota_package(id)
);

CREATE INDEX idx_dt_order_inst_buyer ON dt_billing_order (institution_id, buyer_user_id, created_at);

CREATE TABLE dt_error_diagnosis (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    classroom_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    turn_id BIGINT,
    topic_name VARCHAR(128) NOT NULL,
    error_category VARCHAR(32) NOT NULL,
    confidence DECIMAL(4, 3) NOT NULL DEFAULT 0.750,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_dt_diag_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_diag_class FOREIGN KEY (classroom_id) REFERENCES dt_classroom(id),
    CONSTRAINT fk_dt_diag_student FOREIGN KEY (student_id) REFERENCES dt_user(id)
);

CREATE INDEX idx_dt_diag_class_cat ON dt_error_diagnosis (institution_id, classroom_id, error_category);
