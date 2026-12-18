#!/bin/sh
set -eu

# Резервное копирование PostgreSQL и каталога вложений uploads_data (СТ-05, Ф-14.2).
# Хранит последние BACKUP_KEEP комплектов (по умолчанию 7).

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
COMPOSE_FILE="${COMPOSE_FILE:-$SCRIPT_DIR/docker-compose.yml}"
ENV_FILE="${ENV_FILE:-$SCRIPT_DIR/.env}"
BACKUP_DIR="${BACKUP_DIR:-$SCRIPT_DIR/../backups}"
BACKUP_KEEP="${BACKUP_KEEP:-7}"
COMPOSE_PROJECT_NAME="${COMPOSE_PROJECT_NAME:-}"

if [ -f "$ENV_FILE" ]; then
    set -a
    # shellcheck disable=SC1090
    . "$ENV_FILE"
    set +a
fi

POSTGRES_DB="${POSTGRES_DB:-teamlink}"
POSTGRES_USER="${POSTGRES_USER:-teamlink}"
TIMESTAMP=$(date +"%Y%m%d-%H%M%S")
DB_DUMP="$BACKUP_DIR/teamlink-db-$TIMESTAMP.dump"
UPLOADS_ARCHIVE="$BACKUP_DIR/teamlink-uploads-$TIMESTAMP.tar.gz"

mkdir -p "$BACKUP_DIR"

compose_cmd() {
    if [ -n "$COMPOSE_PROJECT_NAME" ]; then
        docker compose -p "$COMPOSE_PROJECT_NAME" -f "$COMPOSE_FILE" "$@"
    else
        docker compose -f "$COMPOSE_FILE" "$@"
    fi
}

echo "[backup] Сохранение БД '$POSTGRES_DB' -> $DB_DUMP"
compose_cmd exec -T db pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc > "$DB_DUMP"
test -s "$DB_DUMP"

echo "[backup] Сохранение тома uploads_data -> $UPLOADS_ARCHIVE"
compose_cmd run --rm --no-deps --entrypoint sh backend -c "tar -czf - -C /app/uploads ." > "$UPLOADS_ARCHIVE"
test -s "$UPLOADS_ARCHIVE"

prune_old() {
    pattern=$1
    # shellcheck disable=SC2012
    ls -1t "$BACKUP_DIR"/$pattern 2>/dev/null | awk -v keep="$BACKUP_KEEP" 'NR > keep' | while IFS= read -r old_file; do
        rm -f "$old_file"
        echo "[backup] Удалена устаревшая копия: $old_file"
    done
}

prune_old "teamlink-db-*.dump"
prune_old "teamlink-uploads-*.tar.gz"

echo "[backup] Готово: $(basename "$DB_DUMP"), $(basename "$UPLOADS_ARCHIVE")"
