-- V4: поля профиля и отзыва токенов в users + монотонные отметки прочтения комментариев в темах.

ALTER TABLE users
    ADD COLUMN position             VARCHAR(255) NOT NULL DEFAULT '',
    ADD COLUMN must_change_password BOOLEAN      NOT NULL DEFAULT FALSE,
    ADD COLUMN token_version        INTEGER      NOT NULL DEFAULT 0 CHECK (token_version >= 0);

CREATE TABLE topic_comment_reads (
    topic_id        BIGINT      NOT NULL REFERENCES topics (id) ON DELETE CASCADE,
    user_id         BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    last_comment_id BIGINT      NOT NULL DEFAULT 0 CHECK (last_comment_id >= 0),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (topic_id, user_id)
);

CREATE INDEX idx_topic_comment_reads_user ON topic_comment_reads (user_id);
