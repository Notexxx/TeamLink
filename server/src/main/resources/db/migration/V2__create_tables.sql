-- V2: создание всех 11 таблиц предметной области TeamLink, ограничений, индексов и стандартных категорий.

CREATE TABLE users (
    id            BIGSERIAL    PRIMARY KEY,
    email         VARCHAR(255) NOT NULL UNIQUE,
    full_name     VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role          VARCHAR(20)  NOT NULL CHECK (role IN ('ADMIN', 'MANAGER', 'EXECUTOR')),
    is_active     BOOLEAN      NOT NULL DEFAULT TRUE,
    email_notify  BOOLEAN      NOT NULL DEFAULT TRUE,
    failed_logins INTEGER      NOT NULL DEFAULT 0 CHECK (failed_logins >= 0),
    locked_until  TIMESTAMPTZ  NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE projects (
    id          BIGSERIAL    PRIMARY KEY,
    name        VARCHAR(200) NOT NULL,
    description TEXT         NOT NULL DEFAULT '',
    owner_id    BIGINT       NOT NULL REFERENCES users (id),
    is_archived BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_projects_owner_id ON projects (owner_id);

CREATE TABLE project_members (
    project_id BIGINT      NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    user_id    BIGINT      NOT NULL REFERENCES users (id),
    joined_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    is_active  BOOLEAN     NOT NULL DEFAULT TRUE,
    PRIMARY KEY (project_id, user_id)
);

CREATE INDEX idx_project_members_user_id ON project_members (user_id);

CREATE TABLE categories (
    id         BIGSERIAL    PRIMARY KEY,
    project_id BIGINT       NULL REFERENCES projects (id) ON DELETE CASCADE,
    name       VARCHAR(100) NOT NULL,
    color      VARCHAR(20)  NOT NULL DEFAULT '#6B7280',
    CONSTRAINT uq_categories_project_name UNIQUE NULLS NOT DISTINCT (project_id, name)
);

INSERT INTO categories (project_id, name, color)
VALUES
    (NULL, 'Задача', '#3B82F6'),
    (NULL, 'Ошибка в системе', '#EF4444'),
    (NULL, 'Вопрос', '#F59E0B'),
    (NULL, 'Прочее', '#6B7280')
ON CONFLICT DO NOTHING;

CREATE TABLE topics (
    id          BIGSERIAL    PRIMARY KEY,
    project_id  BIGINT       NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    category_id BIGINT       NOT NULL REFERENCES categories (id),
    author_id   BIGINT       NOT NULL REFERENCES users (id),
    title       VARCHAR(300) NOT NULL,
    body        TEXT         NOT NULL,
    status      VARCHAR(20)  NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'CLOSED')),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_topics_project_status ON topics (project_id, status);
CREATE INDEX idx_topics_fts
    ON topics USING GIN (to_tsvector('russian', coalesce(title, '') || ' ' || coalesce(body, '')));

CREATE TABLE comments (
    id         BIGSERIAL   PRIMARY KEY,
    topic_id   BIGINT      NOT NULL REFERENCES topics (id) ON DELETE CASCADE,
    author_id  BIGINT      NOT NULL REFERENCES users (id),
    body       TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    edited_at  TIMESTAMPTZ NULL
);

CREATE INDEX idx_comments_topic_created ON comments (topic_id, created_at);
CREATE INDEX idx_comments_fts
    ON comments USING GIN (to_tsvector('russian', coalesce(body, '')));

CREATE TABLE letters (
    id        BIGSERIAL    PRIMARY KEY,
    sender_id BIGINT       NOT NULL REFERENCES users (id),
    subject   VARCHAR(300) NOT NULL,
    body      TEXT         NOT NULL,
    sent_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_letters_sender_sent ON letters (sender_id, sent_at DESC);
CREATE INDEX idx_letters_fts
    ON letters USING GIN (to_tsvector('russian', coalesce(subject, '') || ' ' || coalesce(body, '')));

CREATE TABLE letter_recipients (
    letter_id BIGINT      NOT NULL REFERENCES letters (id) ON DELETE CASCADE,
    user_id   BIGINT      NOT NULL REFERENCES users (id),
    read_at   TIMESTAMPTZ NULL,
    PRIMARY KEY (letter_id, user_id)
);

CREATE INDEX idx_letter_recipients_user_read ON letter_recipients (user_id, read_at);

CREATE TABLE attachments (
    id           BIGSERIAL    PRIMARY KEY,
    comment_id   BIGINT       NULL REFERENCES comments (id) ON DELETE CASCADE,
    letter_id    BIGINT       NULL REFERENCES letters (id) ON DELETE CASCADE,
    uploader_id  BIGINT       NOT NULL REFERENCES users (id),
    file_name    VARCHAR(255) NOT NULL,
    size         BIGINT       NOT NULL CHECK (size >= 0 AND size <= 20971520),
    mime_type    VARCHAR(255) NOT NULL,
    storage_path VARCHAR(500) NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_attachments_parent CHECK (
        (comment_id IS NOT NULL AND letter_id IS NULL)
        OR (comment_id IS NULL AND letter_id IS NOT NULL)
    )
);

CREATE INDEX idx_attachments_comment_id ON attachments (comment_id) WHERE comment_id IS NOT NULL;
CREATE INDEX idx_attachments_letter_id ON attachments (letter_id) WHERE letter_id IS NOT NULL;

CREATE TABLE direct_messages (
    id           BIGSERIAL   PRIMARY KEY,
    sender_id    BIGINT      NOT NULL REFERENCES users (id),
    recipient_id BIGINT      NOT NULL REFERENCES users (id),
    client_id    UUID        NOT NULL,
    body         TEXT        NOT NULL,
    sent_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    read_at      TIMESTAMPTZ NULL,
    CONSTRAINT uq_direct_messages_sender_client UNIQUE (sender_id, client_id)
);

CREATE INDEX idx_direct_messages_dialog ON direct_messages (sender_id, recipient_id, sent_at);
CREATE INDEX idx_direct_messages_fts
    ON direct_messages USING GIN (to_tsvector('russian', coalesce(body, '')));

CREATE TABLE notifications (
    id         BIGSERIAL   PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    type       VARCHAR(50) NOT NULL CHECK (
        type IN (
            'PROJECT_ASSIGNED',
            'TOPIC_CREATED',
            'COMMENT_ADDED',
            'TOPIC_UPDATED',
            'MESSAGE_RECEIVED',
            'MAIL_RECEIVED'
        )
    ),
    payload    TEXT        NOT NULL DEFAULT '{}',
    is_read    BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_notifications_user_read ON notifications (user_id, is_read);
