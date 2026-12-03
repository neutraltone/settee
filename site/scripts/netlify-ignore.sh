#!/bin/sh
# Netlify's ignore command: exit 0 skips the build, exit 1 builds. It skips when neither site/ nor
# docs/PRIVACY.md changed since the last build, because each production deploy costs credits.
#
# A plain `git diff` isn't enough. On a first build Netlify's cached commit can be the current one,
# which looks like nothing changed, and the commit it last built can be missing from its clone.
# Both build.
set -u

cached=${CACHED_COMMIT_REF:-}
current=${COMMIT_REF:-HEAD}

[ -n "$cached" ] || exit 1
[ "$cached" != "$current" ] || exit 1
cd "$(git rev-parse --show-toplevel)" || exit 1
git cat-file -e "$cached^{commit}" 2>/dev/null || exit 1

git diff --quiet "$cached" "$current" -- site docs/PRIVACY.md && exit 0
exit 1
