#!/usr/bin/env bash
# Prints the number the NEXT beta will get from CI (see beta.yml, job "number"): the published title + 1.
# Use THIS number in the commit title, in the site news, and when telling the owner — never count your own.
# A failed or cancelled run does not consume a number; a fix pushed after a failure gets the same one.
set -euo pipefail
repo="${1:-eai-apps/YAiPlayer}"
cur=$(gh api "repos/$repo/releases/tags/beta" --jq .name 2>/dev/null || true)   # by tag: the list pages the beta out
if [[ "$cur" =~ ^6\.([0-9]+) ]]; then n=$((10#${BASH_REMATCH[1]} + 1)); else n=1; fi
printf 'опубликована: %s\nследующая бета: 6.%02d\n' "${cur:-нет}" "$n"
running=$(gh api "repos/$repo/actions/workflows/beta.yml/runs?status=in_progress&per_page=5" --jq '.total_count' 2>/dev/null || echo 0)
if [[ "$running" != "0" ]]; then echo "ВНИМАНИЕ: сборка беты уже идёт ($running). Новый push её отменит (concurrency) — подожди или объедини правки."; fi
