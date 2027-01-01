-- v0.5.0: Reusable LLM provider connections, on-demand session compaction,
-- multiple_select quiz support, and per-document chunk/vector index tracking.

CREATE TABLE dt_provider_connection (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    name VARCHAR(128) NOT NULL,
    provider_type VARCHAR(32) NOT NULL,
    region VARCHAR(32) NOT NULL DEFAULT 'GLOBAL',
    base_url VARCHAR(512) NOT NULL,
    api_key VARCHAR(512) NOT NULL DEFAULT '',
    default_model VARCHAR(128) NOT NULL,
    purpose VARCHAR(32) NOT NULL DEFAULT 'CHAT',
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    timeout_seconds INT NOT NULL DEFAULT 20,
    last_check_status VARCHAR(32) NOT NULL DEFAULT 'UNCHECKED',
    last_check_latency_ms INT,
    last_check_message VARCHAR(255),
    last_checked_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dt_provider_inst_name UNIQUE (institution_id, name),
    CONSTRAINT fk_dt_provider_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id)
);

CREATE INDEX idx_dt_provider_inst_purpose ON dt_provider_connection (institution_id, purpose, is_default);

CREATE TABLE dt_tutor_session_compaction (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    classroom_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    courseware_id BIGINT,
    compacted_through_turn_id BIGINT NOT NULL,
    compacted_turn_count INT NOT NULL,
    kept_recent_turns INT NOT NULL,
    summary_text TEXT NOT NULL,
    tokens_before INT NOT NULL,
    tokens_after INT NOT NULL,
    tokens_saved INT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_dt_compact_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_compact_class FOREIGN KEY (classroom_id) REFERENCES dt_classroom(id),
    CONSTRAINT fk_dt_compact_student FOREIGN KEY (student_id) REFERENCES dt_user(id)
);

CREATE INDEX idx_dt_compact_scope ON dt_tutor_session_compaction (institution_id, classroom_id, student_id, courseware_id, id);

CREATE TABLE dt_courseware_chunk_index (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    courseware_id BIGINT NOT NULL,
    page_box_id BIGINT NOT NULL,
    page_no INT NOT NULL,
    token_fingerprint VARCHAR(512) NOT NULL,
    embedding_json TEXT NOT NULL,
    embedding_model VARCHAR(64) NOT NULL DEFAULT 'local-hash-v1',
    vector_dim INT NOT NULL DEFAULT 32,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_dt_chunk_idx_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_chunk_idx_cw FOREIGN KEY (courseware_id) REFERENCES dt_courseware(id) ON DELETE CASCADE
);

CREATE INDEX idx_dt_chunk_idx_inst_cw ON dt_courseware_chunk_index (institution_id, courseware_id);

ALTER TABLE dt_quiz_question ADD COLUMN question_type VARCHAR(32) NOT NULL DEFAULT 'single_choice';
ALTER TABLE dt_quiz_question ADD COLUMN correct_indices_json VARCHAR(128);
ALTER TABLE dt_quiz_question ADD COLUMN allow_partial_credit BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE dt_quiz_attempt ADD COLUMN earned_points DECIMAL(8, 2) NOT NULL DEFAULT 0.00;
