-- V3: разрешить временно непривязанные вложения (comment_id IS NULL AND letter_id IS NULL),
-- сохранив запрет на одновременную привязку файла к комментарию и письму.

ALTER TABLE attachments
    DROP CONSTRAINT chk_attachments_parent;

ALTER TABLE attachments
    ADD CONSTRAINT chk_attachments_parent CHECK (
        NOT (comment_id IS NOT NULL AND letter_id IS NOT NULL)
    );

CREATE INDEX idx_attachments_uploader_pending
    ON attachments (uploader_id)
    WHERE comment_id IS NULL AND letter_id IS NULL;
