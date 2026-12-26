#!/usr/bin/env bash
# Keeps private things out of the repository. Two git hooks from one file, install both in a clone:
#   cp scripts/check-leaks.sh .git/hooks/pre-commit && cp scripts/check-leaks.sh .git/hooks/pre-push
# pre-commit looks at what is being committed, pre-push once more at every commit that leaves. Secrets are looked for
# by two scanners, gitleaks and trufflehog. Copies, not links: a link stops working, silently, on a branch without this file.
# Private words, one regex per line, live outside the repository: .git/info/private-words.txt. No list, no push.
# A private remote needs no check: git config --add leakcheck.skip <url>
set -uo pipefail
mode=push; [ "$(basename "$0")" = pre-commit ] && mode=commit
remote=${1:-} url=${2:-}
[ $mode = push ] && git config --get-all leakcheck.skip | grep -qxF "$url" && exit 0
words=$(git rev-parse --git-common-dir)/info/private-words.txt
[ -s "$words" ] || { echo "✗ $words is missing: nothing to check against, stopped"; exit 1; }
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
list=$tmp/words
grep -vE '^(#|$)' "$words" > "$list"
scanner() {
  local path; path=$(git config "leakcheck.$1" || command -v "$1")
  [ -x "$path" ] || { echo "✗ $1 not found (git config leakcheck.$1 <path>), secrets cannot be checked" >&2; return 1; }
  echo "$path"
}
gitleaks=$(scanner gitleaks) || exit 1
trufflehog=$(scanner trufflehog) || exit 1
# Files on disk, no network: nothing is sent anywhere to be verified.
second_scan() { "$trufflehog" filesystem "$1" --no-verification --no-update --fail --json 2>/dev/null | grep -oE '"DetectorName":"[^"]+"' | sort -u; [ "${PIPESTATUS[0]}" = 0 ]; }
# Notes and local settings that must never be committed, whatever is in them.
files='(^|/)(STATUS|CLAUDE|RESEARCH|REVIEW[^/]*)\.md$|(^|/)\.env$|(^|/)\.env\.[^e]|(^|/)\.(ha-)?token$|^server/(local|workdir)/|\.(jsonl|log|p12|apk|bak[^/]*)$|(^|/)stress\.txt$'

if [ $mode = commit ]; then
  stop() { echo "✗ $1"; bad=1; }
  bad=0
  hit=$(git diff --cached --unified=0 --no-color --text | grep -aE '^\+' | grep -aoiE -f "$list" | sort -u | head -5 | tr '\n' ' ')
  [ -z "$hit" ] || stop "private words: $hit"
  names=$(git -c core.quotePath=false diff --cached --name-only --diff-filter=d)
  hit=$(grep -E "$files" <<<"$names" | tr '\n' ' '); [ -z "$hit" ] || stop "files that stay local: $hit"
  hit=$(grep -oiE -f "$list" <<<"$names" | sort -u | tr '\n' ' '); [ -z "$hit" ] || stop "private words in file names: $hit"
  hit=$(git var GIT_AUTHOR_IDENT | grep -vE '@users\.noreply\.github\.com>'); [ -z "$hit" ] || stop "address of the author: $(sed 's/>.*/>/' <<<"$hit")"
  "$gitleaks" git --staged --no-banner --redact --log-level error . || stop "gitleaks: a secret"
  mkdir "$tmp/staged"; git -c core.quotePath=false diff --cached --name-only --diff-filter=d -z | git checkout-index -z --stdin --prefix="$tmp/staged/"
  second_scan "$tmp/staged" || stop "trufflehog: a secret"
  [ "$bad" = 0 ] || { echo "Nothing was committed."; exit 1; }
  exit 0
fi

none=$(git hash-object --stdin </dev/null | tr '0-9a-f' '0')
bad=0
say() { echo "✗ $(git log -1 --format='%h %s' "$1" | cut -c1-70): $2"; bad=1; }
while read -r _ sha ref old; do
  [ "$sha" = "$none" ] && continue
  if [ "$old" != "$none" ] && git cat-file -e "$old" 2>/dev/null; then range=("$old..$sha"); else range=("$sha" --not "--remotes=$remote"); fi
  while read -r c; do
    [ -n "$c" ] || continue
    # Every commit, not only the last state: what was added and removed again stays in the history.
    hit=$(git show -m --format= --unified=0 --no-color --text "$c" | grep -aE '^\+' | grep -anoiE -f "$list" | cut -d: -f2- | sort -u | head -5 | tr '\n' ' ')
    [ -z "$hit" ] || say "$c" "private words: $hit"
    hit=$(git show -s --format='%an%n%ae%n%cn%n%ce%n%B' "$c" | grep -oiE -f "$list" | sort -u | tr '\n' ' ')
    [ -z "$hit" ] || say "$c" "private words in the message or the author: $hit"
    hit=$(git show -s --format='%ae%n%ce' "$c" | grep -vE '@users\.noreply\.github\.com$|^noreply@github\.com$' | sort -u | tr '\n' ' ')
    [ -z "$hit" ] || say "$c" "address of the author: $hit"
    hit=$(git -c core.quotePath=false show -m --format= --name-only --diff-filter=d "$c" | grep -E "$files" | sort -u | tr '\n' ' ')
    [ -z "$hit" ] || say "$c" "files that stay local: $hit"
    hit=$(git -c core.quotePath=false show -m --format= --name-only "$c" | grep -oiE -f "$list" | sort -u | tr '\n' ' ')
    [ -z "$hit" ] || say "$c" "private words in file names: $hit"
    # Every added line of the commit in one file, for the second scanner.
    mkdir "$tmp/$c"; git show -m --format=%B --unified=0 --no-color --text "$c" | sed -nE 's/^\+//p' > "$tmp/$c/added.txt"
    second_scan "$tmp/$c" || say "$c" "trufflehog: a secret"
  done < <(git rev-list "${range[@]}")
  "$gitleaks" git --no-banner --redact --log-level error --log-opts="${range[*]}" . || { echo "✗ gitleaks: a secret in $ref"; bad=1; }
done
[ "$bad" = 0 ] || { echo "Nothing was pushed to $url. Fix the commits themselves: a later commit does not remove it from the history."; exit 1; }
