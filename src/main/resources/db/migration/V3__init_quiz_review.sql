-- PDF-grounded classroom quizzes, graded student attempts, and SM-2 spaced repetition review cards.

CREATE TABLE dt_quiz (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    classroom_id BIGINT NOT NULL,
    courseware_id BIGINT NOT NULL,
    creator_id BIGINT NOT NULL,
    title VARCHAR(160) NOT NULL,
    question_count INT NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PUBLISHED',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_dt_quiz_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_quiz_class FOREIGN KEY (classroom_id) REFERENCES dt_classroom(id),
    CONSTRAINT fk_dt_quiz_cw FOREIGN KEY (courseware_id) REFERENCES dt_courseware(id),
    CONSTRAINT fk_dt_quiz_creator FOREIGN KEY (creator_id) REFERENCES dt_user(id)
);

CREATE TABLE dt_quiz_question (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    quiz_id BIGINT NOT NULL,
    seq INT NOT NULL,
    topic_name VARCHAR(80) NOT NULL,
    prompt TEXT NOT NULL,
    options_json TEXT NOT NULL,
    correct_index INT NOT NULL,
    hint_text TEXT NOT NULL,
    explanation TEXT NOT NULL,
    source_box_id BIGINT,
    source_page INT NOT NULL DEFAULT 1,
    norm_x DOUBLE NOT NULL DEFAULT 0,
    norm_y DOUBLE NOT NULL DEFAULT 0,
    norm_w DOUBLE NOT NULL DEFAULT 0,
    norm_h DOUBLE NOT NULL DEFAULT 0,
    source_excerpt TEXT,
    CONSTRAINT fk_dt_quiz_q_quiz FOREIGN KEY (quiz_id) REFERENCES dt_quiz(id)
);

CREATE TABLE dt_quiz_attempt (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    classroom_id BIGINT NOT NULL,
    quiz_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    total_count INT NOT NULL,
    correct_count INT NOT NULL,
    score_percent INT NOT NULL,
    answers_json TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_dt_attempt_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_attempt_quiz FOREIGN KEY (quiz_id) REFERENCES dt_quiz(id),
    CONSTRAINT fk_dt_attempt_student FOREIGN KEY (student_id) REFERENCES dt_user(id)
);

CREATE TABLE dt_review_card (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    institution_id BIGINT NOT NULL,
    classroom_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    courseware_id BIGINT NOT NULL,
    question_id BIGINT NOT NULL,
    topic_name VARCHAR(80) NOT NULL,
    repetitions INT NOT NULL DEFAULT 0,
    interval_days INT NOT NULL DEFAULT 1,
    ease_factor DECIMAL(4,2) NOT NULL DEFAULT 2.50,
    wrong_count INT NOT NULL DEFAULT 1,
    next_review_at TIMESTAMP NOT NULL,
    last_reviewed_at TIMESTAMP,
    status VARCHAR(32) NOT NULL DEFAULT 'DUE',
    CONSTRAINT uk_dt_review_student_question UNIQUE (student_id, question_id),
    CONSTRAINT fk_dt_review_inst FOREIGN KEY (institution_id) REFERENCES dt_institution(id),
    CONSTRAINT fk_dt_review_class FOREIGN KEY (classroom_id) REFERENCES dt_classroom(id),
    CONSTRAINT fk_dt_review_student FOREIGN KEY (student_id) REFERENCES dt_user(id),
    CONSTRAINT fk_dt_review_question FOREIGN KEY (question_id) REFERENCES dt_quiz_question(id)
);

CREATE INDEX idx_dt_quiz_class ON dt_quiz (institution_id, classroom_id);
CREATE INDEX idx_dt_quiz_q_quiz ON dt_quiz_question (quiz_id, seq);
CREATE INDEX idx_dt_attempt_student ON dt_quiz_attempt (institution_id, student_id, created_at);
CREATE INDEX idx_dt_review_due ON dt_review_card (institution_id, student_id, status, next_review_at);
