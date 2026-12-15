-- Four-tier institutional academic schema, PDFBox BBox index, minor safety policies, and usage ledger.

CREATE TABLE dt_institution (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    default_child_daily_minutes INT NOT NULL DEFAULT 90,
    default_curfew_start VARCHAR(5) NOT NULL DEFAULT '22:00',
    default_curfew_end VARCHAR(5) NOT NULL DEFAULT '07:00',
    credit_balance_cents BIGINT NOT NULL DEFAULT 100000,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dt_institution_code UNIQUE (code)
);

CREATE TABLE dt_user (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    display_name VARCHAR(128) NOT NULL,
    role VARCHAR(32) NOT NULL,
    audience_type VARCHAR(32) NOT NULL DEFAULT 'AUDIENCE_ADULT',
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dt_user_inst_username UNIQUE (institution_id, username),
    CONSTRAINT fk_dt_user_institution FOREIGN KEY (institution_id) REFERENCES dt_institution(id)
);

CREATE INDEX idx_dt_user_inst_role ON dt_user (institution_id, role);

CREATE TABLE dt_classroom (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    instructor_id BIGINT NOT NULL,
    name VARCHAR(128) NOT NULL,
    subject VARCHAR(64) NOT NULL DEFAULT 'General',
    invite_code VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dt_classroom_invite_code UNIQUE (invite_code),
    CONSTRAINT fk_dt_classroom_institution FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_classroom_instructor FOREIGN KEY (instructor_id) REFERENCES dt_user(id)
);

CREATE INDEX idx_dt_classroom_inst_instructor ON dt_classroom (institution_id, instructor_id);

CREATE TABLE dt_class_member (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    classroom_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    member_role VARCHAR(32) NOT NULL,
    joined_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dt_class_member UNIQUE (classroom_id, user_id),
    CONSTRAINT fk_dt_class_member_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_class_member_classroom FOREIGN KEY (classroom_id) REFERENCES dt_classroom(id),
    CONSTRAINT fk_dt_class_member_user FOREIGN KEY (user_id) REFERENCES dt_user(id)
);

CREATE INDEX idx_dt_class_member_inst_user ON dt_class_member (institution_id, user_id);

CREATE TABLE dt_guardian_link (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    guardian_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    relation VARCHAR(32) NOT NULL DEFAULT 'PARENT',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dt_guardian_link UNIQUE (guardian_id, student_id),
    CONSTRAINT fk_dt_guardian_link_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_guardian_link_guardian FOREIGN KEY (guardian_id) REFERENCES dt_user(id),
    CONSTRAINT fk_dt_guardian_link_student FOREIGN KEY (student_id) REFERENCES dt_user(id)
);

CREATE TABLE dt_courseware (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    uploader_id BIGINT NOT NULL,
    title VARCHAR(255) NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    storage_path VARCHAR(512) NOT NULL,
    sha256 VARCHAR(64) NOT NULL,
    page_count INT NOT NULL DEFAULT 0,
    box_count INT NOT NULL DEFAULT 0,
    status VARCHAR(32) NOT NULL DEFAULT 'READY',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_dt_courseware_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_courseware_uploader FOREIGN KEY (uploader_id) REFERENCES dt_user(id)
);

CREATE INDEX idx_dt_courseware_inst ON dt_courseware (institution_id, created_at);

CREATE TABLE dt_courseware_page_box (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    courseware_id BIGINT NOT NULL,
    page_no INT NOT NULL,
    box_index INT NOT NULL,
    block_type VARCHAR(32) NOT NULL DEFAULT 'PARAGRAPH',
    text_content TEXT NOT NULL,
    x0 DOUBLE NOT NULL,
    y0 DOUBLE NOT NULL,
    x1 DOUBLE NOT NULL,
    y1 DOUBLE NOT NULL,
    page_width DOUBLE NOT NULL,
    page_height DOUBLE NOT NULL,
    norm_x DOUBLE NOT NULL,
    norm_y DOUBLE NOT NULL,
    norm_w DOUBLE NOT NULL,
    norm_h DOUBLE NOT NULL,
    CONSTRAINT fk_dt_page_box_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_page_box_courseware FOREIGN KEY (courseware_id) REFERENCES dt_courseware(id) ON DELETE CASCADE
);

CREATE INDEX idx_dt_page_box_cw_page ON dt_courseware_page_box (courseware_id, page_no, box_index);

CREATE TABLE dt_classroom_courseware (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    classroom_id BIGINT NOT NULL,
    courseware_id BIGINT NOT NULL,
    published_by BIGINT NOT NULL,
    published_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dt_classroom_courseware UNIQUE (classroom_id, courseware_id),
    CONSTRAINT fk_dt_cw_pub_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_cw_pub_classroom FOREIGN KEY (classroom_id) REFERENCES dt_classroom(id),
    CONSTRAINT fk_dt_cw_pub_courseware FOREIGN KEY (courseware_id) REFERENCES dt_courseware(id) ON DELETE CASCADE
);

CREATE TABLE dt_safety_policy (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    scope_type VARCHAR(32) NOT NULL,
    scope_id BIGINT NOT NULL,
    daily_limit_minutes INT NOT NULL DEFAULT 90,
    daily_limit_turns INT NOT NULL DEFAULT 60,
    curfew_start VARCHAR(5) NOT NULL DEFAULT '22:00',
    curfew_end VARCHAR(5) NOT NULL DEFAULT '07:00',
    timezone VARCHAR(64) NOT NULL DEFAULT 'Asia/Shanghai',
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dt_safety_policy UNIQUE (institution_id, scope_type, scope_id),
    CONSTRAINT fk_dt_safety_policy_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id)
);

CREATE TABLE dt_study_usage (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    classroom_id BIGINT,
    student_id BIGINT NOT NULL,
    usage_date DATE NOT NULL,
    study_minutes INT NOT NULL DEFAULT 0,
    turn_count INT NOT NULL DEFAULT 0,
    voice_minutes DECIMAL(10, 2) NOT NULL DEFAULT 0.00,
    prompt_tokens BIGINT NOT NULL DEFAULT 0,
    completion_tokens BIGINT NOT NULL DEFAULT 0,
    cost_cents DECIMAL(12, 4) NOT NULL DEFAULT 0.0000,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dt_study_usage_day UNIQUE (institution_id, student_id, usage_date),
    CONSTRAINT fk_dt_study_usage_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_study_usage_student FOREIGN KEY (student_id) REFERENCES dt_user(id)
);

CREATE INDEX idx_dt_study_usage_inst_date ON dt_study_usage (institution_id, usage_date);

CREATE TABLE dt_knowledge_gap (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    classroom_id BIGINT NOT NULL,
    courseware_id BIGINT,
    topic_name VARCHAR(128) NOT NULL,
    question_count INT NOT NULL DEFAULT 1,
    miss_count INT NOT NULL DEFAULT 1,
    mastery_score DECIMAL(5, 2) NOT NULL DEFAULT 50.00,
    last_seen_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dt_knowledge_gap UNIQUE (classroom_id, topic_name),
    CONSTRAINT fk_dt_gap_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_gap_classroom FOREIGN KEY (classroom_id) REFERENCES dt_classroom(id)
);

CREATE TABLE dt_tutor_turn (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    classroom_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    courseware_id BIGINT,
    question TEXT NOT NULL,
    answer TEXT NOT NULL,
    citations_json TEXT,
    engine_mode VARCHAR(32) NOT NULL,
    tokens_used INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_dt_turn_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_turn_classroom FOREIGN KEY (classroom_id) REFERENCES dt_classroom(id),
    CONSTRAINT fk_dt_turn_student FOREIGN KEY (student_id) REFERENCES dt_user(id)
);

CREATE INDEX idx_dt_turn_student ON dt_tutor_turn (institution_id, student_id, created_at);
