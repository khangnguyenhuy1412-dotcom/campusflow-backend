#!/usr/bin/env bash
# Blue-green deploy of the CampusFlow backend on one server, without downtime.
#
#   deploy.sh deploy <image>   start the idle colour with <image>, wait until healthy, switch Caddy, stop the old
#   deploy.sh rollback         switch back to the previous colour (its container and image are kept)
#   deploy.sh status           show the active colour and containers
#   deploy.sh reload-proxy     re-read the Caddy config (after the pipeline copied a new Caddyfile)
#
# For a private registry, pass a token on stdin: echo "$TOKEN" | GHCR_USER=me deploy.sh deploy <image>
# The token is used for one docker pull and the login is removed right after.
set -euo pipefail

cd "$(dirname "$0")"
STATE_DIR=state
STATE_FILE="$STATE_DIR/colors.env"
UPSTREAM_FILE="$STATE_DIR/upstream.caddy"
HEALTH_TIMEOUT_SECONDS=${HEALTH_TIMEOUT_SECONDS:-240}

log() { printf '[deploy %s] %s\n' "$(date '+%H:%M:%S')" "$*"; }
fail() { log "ERROR: $*"; exit 1; }

other_colour() { if [ "$1" = blue ]; then echo green; else echo blue; fi; }

load_state() {
    ACTIVE="" BLUE_IMAGE="" GREEN_IMAGE=""
    if [ -f "$STATE_FILE" ]; then
        # shellcheck disable=SC1090
        . "./$STATE_FILE"
    fi
}

save_state() {
    mkdir -p "$STATE_DIR"
    printf 'ACTIVE=%s\nBLUE_IMAGE=%s\nGREEN_IMAGE=%s\n' "$ACTIVE" "$BLUE_IMAGE" "$GREEN_IMAGE" > "$STATE_FILE.tmp"
    mv "$STATE_FILE.tmp" "$STATE_FILE"
}

compose() {
    BLUE_IMAGE="${BLUE_IMAGE:-campusflow-app:unset}" GREEN_IMAGE="${GREEN_IMAGE:-campusflow-app:unset}" \
        docker compose "$@"
}

image_of() { if [ "$1" = blue ]; then echo "$BLUE_IMAGE"; else echo "$GREEN_IMAGE"; fi; }

write_upstream() {
    mkdir -p "$STATE_DIR"
    printf 'to app-%s:8080\n' "$1" > "$UPSTREAM_FILE.tmp"
    mv "$UPSTREAM_FILE.tmp" "$UPSTREAM_FILE"
}

reload_proxy() {
    # A Caddy reload is graceful: requests in flight finish on the old config
    compose exec -T caddy caddy reload --config /etc/caddy/Caddyfile --adapter caddyfile
}

wait_healthy() {
    local container="campusflow-prod-app-$1" waited=0 status
    while [ "$waited" -lt "$HEALTH_TIMEOUT_SECONDS" ]; do
        status=$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$container" 2>/dev/null || echo missing)
        case "$status" in
            healthy) return 0 ;;
            # "restarting": the app crashed on start (bad config, failed migration) and Docker restarts it
            unhealthy | exited | dead | restarting | missing) break ;;
        esac
        sleep 3
        waited=$((waited + 3))
    done
    log "$container is '$status' after ${waited}s; last log lines:"
    docker logs --tail 60 "$container" 2>&1 || true
    return 1
}

pull_image() {
    local image=$1
    if [ ! -t 0 ] && [ -n "${GHCR_USER:-}" ]; then
        local token
        token=$(cat)
        if [ -n "$token" ]; then
            printf '%s' "$token" | docker login ghcr.io -u "$GHCR_USER" --password-stdin >/dev/null
            trap 'docker logout ghcr.io >/dev/null 2>&1 || true' EXIT
        fi
    fi
    log "Pulling $image"
    docker pull --quiet "$image" >/dev/null
}

ensure_base_services() {
    [ -f .env ] || fail ".env is missing in $(pwd): create it from .env.example first"
    # Caddy needs an upstream file even before the first app exists
    [ -f "$UPSTREAM_FILE" ] || write_upstream blue
    compose up -d --wait mysql caddy
}

remove_unused_images() {
    # Keep the images of both colours (the idle one is the rollback target); drop older releases
    local repo=${1%:*}
    docker images "$repo" --format '{{.Repository}}:{{.Tag}}' | while read -r image; do
        if [ "$image" != "$BLUE_IMAGE" ] && [ "$image" != "$GREEN_IMAGE" ]; then
            docker rmi "$image" >/dev/null 2>&1 || true
        fi
    done
}

switch_to() {
    local target=$1 previous=$2
    write_upstream "$target"
    reload_proxy
    ACTIVE=$target
    save_state
    log "Traffic now goes to app-$target"
    if [ -n "$previous" ] && [ "$previous" != "$target" ]; then
        # Let requests already sent to the old colour finish, then stop it gracefully (Spring waits up to 30s)
        sleep 5
        compose stop app-"$previous"
        log "Stopped app-$previous (kept for rollback)"
    fi
}

cmd_deploy() {
    local image=${1:-}
    [ -n "$image" ] || fail "usage: deploy.sh deploy <image>"
    load_state
    local previous=$ACTIVE target
    target=$(other_colour "${previous:-green}")

    pull_image "$image"
    ensure_base_services

    if [ "$target" = blue ]; then BLUE_IMAGE=$image; else GREEN_IMAGE=$image; fi
    log "Starting app-$target with $image (active: ${previous:-none})"
    compose up -d --no-deps --force-recreate app-"$target"

    if ! wait_healthy "$target"; then
        compose stop app-"$target" || true
        fail "app-$target did not become healthy; traffic stays on ${previous:-nothing}"
    fi
    switch_to "$target" "$previous"
    remove_unused_images "$image"
    log "Deployed $image"
}

cmd_rollback() {
    load_state
    [ -n "$ACTIVE" ] || fail "nothing deployed yet"
    local current=$ACTIVE previous
    previous=$(other_colour "$current")
    local image
    image=$(image_of "$previous")
    [ -n "$image" ] || fail "no previous release to roll back to"
    log "Rolling back from app-$current to app-$previous ($image)"
    compose up -d --no-deps app-"$previous"
    wait_healthy "$previous" || fail "app-$previous did not become healthy; traffic stays on app-$current"
    switch_to "$previous" "$current"
    log "Rolled back to $image"
}

cmd_status() {
    load_state
    echo "active colour: ${ACTIVE:-none}"
    echo "blue image:    ${BLUE_IMAGE:-none}"
    echo "green image:   ${GREEN_IMAGE:-none}"
    compose --profile blue --profile green ps
}

case "${1:-}" in
    deploy) shift; cmd_deploy "$@" ;;
    rollback) cmd_rollback ;;
    status) cmd_status ;;
    reload-proxy) load_state; reload_proxy ;;
    *) echo "usage: deploy.sh deploy <image> | rollback | status | reload-proxy" >&2; exit 2 ;;
esac
