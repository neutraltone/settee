#!/bin/sh
# Did this pull request, or this push, change only site/? If so, writes site-only=true to
# $GITHUB_OUTPUT, and the Android jobs skip their work. In any doubt it writes nothing, which means
# do the work: a wrong yes would pass the required checks with nothing tested.
#
# Reads GITHUB_EVENT_NAME, and BEFORE (github.event.before) on a push. Needs a checkout two commits
# deep. Both answers exit 0.
set -u

everything() {
  echo "Doing the Android work: $1."
  exit 0
}

parents=$(git rev-list --parents -n 1 HEAD 2>/dev/null) || everything "the commit can't be read"
# HEAD, its first parent and, on a merge, its second. A shallow clone hides the ones it hasn't got.
# shellcheck disable=SC2086
set -- $parents

case ${GITHUB_EVENT_NAME:-} in
  pull_request)
    # Actions checks out the merge of the PR into its base, so the first parent is the base.
    [ "$#" -eq 3 ] || everything "this isn't the merge of a pull request"
    ;;
  push)
    # Squash merging pushes one commit. Any other push may have more commits than the last one.
    [ "$#" -ge 2 ] && [ "${BEFORE:-}" = "$2" ] || everything "the push isn't one commit"
    ;;
  *) everything "only pull requests and pushes can skip it" ;;
esac

# Asking git about everything but site/ leaves no file names to read wrongly, and a file moved from
# app/ into site/ counts as a change to app/.
git diff --quiet --no-renames --ignore-submodules=none "$2" HEAD -- ':(top)' ':(top,exclude)site/'
case $? in
  0) ;;
  1) everything "something outside site/ changed" ;;
  *) everything "the changes can't be read" ;;
esac
git diff --quiet "$2" HEAD -- ':(top)site/'
[ $? -eq 1 ] || everything "nothing in site/ changed"

echo "Only site/ changed, so the Android work is skipped."
echo "site-only=true" >> "$GITHUB_OUTPUT"
