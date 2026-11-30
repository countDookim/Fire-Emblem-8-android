#!/usr/bin/env bash
# Targeted and full test runner for Fire-Emblem-8-android.
# See `./tools/test.sh --list` for subsystems and usage examples.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [[ -f "$ROOT/.assets.env" ]]; then
    # shellcheck disable=SC1091
    source "$ROOT/.assets.env"
fi

SUITES=(audio savemenu tutorial battle-anim events enemy-phase player-phase worldmap boot alloc)

is_known_suite() {
    local candidate="$1"
    for s in "${SUITES[@]}"; do
        if [[ "$s" == "$candidate" ]]; then
            return 0
        fi
    done
    return 1
}

all_tokens_are_suites() {
    local IFS=','
    local -a parts
    read -ra parts <<< "$1"
    [[ "${#parts[@]}" -gt 0 ]] || return 1
    for p in "${parts[@]}"; do
        is_known_suite "$p" || return 1
    done
    return 0
}

usage() {
    cat <<'EOF'
Usage: ./tools/test.sh <target> [gradle args...]

Targets:
  --list, -h     Show subsystem suites, file counts, and examples
  unit           All fast unit tests across library & :game modules (~200 tests, <10s warm)
  full           Full JVM suite (`./gradlew jvmTest --continue`)
  <suite>        Named :testing subsystem (or comma-separated list):
                   audio, savemenu, tutorial, battle-anim, events,
                   enemy-phase, player-phase, worldmap, boot, alloc
  <pattern>      Class name, filename fragment, or FQN pattern (auto-detects module(s))

Examples:
  ./tools/test.sh unit
  ./tools/test.sh MapAnimInfoBoxEdgeTest
  ./tools/test.sh TitleSlotSelectDrawDifferentialTest SaveDrawEffectsDifferentialTest
  ./tools/test.sh savemenu
  ./tools/test.sh savemenu,tutorial --rerun-tasks
  ./tools/test.sh "*HelpBox*" --info
  ./tools/test.sh full
EOF
    echo ""
    echo "Suite test file counts under testing/src/test:"
    python3 - <<'PY'
import glob, os, fnmatch

suites = {
    "audio": ["*M4a*", "*Sound*", "*Tone*", "*Audio*"],
    "savemenu": ["*Save*", "*Title*", "*Difficulty*", "*HelpBox*", "*HelpPrompt*", "*BoxDialogue*"],
    "tutorial": ["*EasyTutorial*", "*BoxDialogue*", "*ForecastTutorial*", "*EventShinningCursor*"],
    "battle-anim": ["*BattleAnim*", "*Ekr*", "*Efx*", "*Banim*", "*BattleAis*", "*PostBattle*"],
    "events": ["*Event*", "*Talk*", "*Face*", "*Chapter1*", "*Prologue*", "*GameOver*"],
    "enemy-phase": ["*EnemyPhase*", "*Cp*", "*Ai*", "*Phase*", "*BmxFade*", "*MapAnim*", "*Battle*", "*LevelUp*", "*D23*"],
    "player-phase": ["*PlayerPhase*", "*Move*", "*PathArrow*", "*Range*", "*Menu*", "*Forecast*", "*Target*", "*BmMap*", "*Unit*"],
    "worldmap": ["*WorldMap*", "*Wm*", "*Gmap*"],
    "boot": ["*Boot*", "*Wire*", "*AppRomPath*", "*OpAnim*", "*OpSubtitle*", "*Intro*", "*HealthSafety*"],
}
files = sorted(glob.glob("testing/src/test/kotlin/**/*.kt", recursive=True))
stems = [os.path.splitext(os.path.basename(f))[0] for f in files]
alloc_count = sum("AllocationMeter" in open(f).read() for f in files)
for name, pats in suites.items():
    cnt = sum(any(fnmatch.fnmatch(s, p) for p in pats) for s in stems)
    print(f"  {name:14s} {cnt:3d} files  ({', '.join(pats)})")
print(f"  {'alloc':14s} {alloc_count:3d} files  (AllocationMeter classes, serialTest)")
PY
}

if [[ "$#" -eq 0 ]] || [[ "$1" == "-h" ]] || [[ "$1" == "--help" ]] || [[ "$1" == "--list" ]]; then
    usage
    exit 0
fi

TARGET="$1"
shift || true

UNIT_TASKS=(
    :gba:vfs:jvmTest :gba:data:jvmTest :gba:core:jvmTest :gba:render:jvmTest
    :gba:input:jvmTest :gba:audio:jvmTest :gba:extract:jvmTest
    :engine:core:jvmTest :engine:data:jvmTest :engine:input:jvmTest :engine:render:jvmTest
    :engine:script:jvmTest :engine:text:jvmTest :engine:extract:jvmTest :engine:save:jvmTest
    :game:jvmTest :tools:extract:test
)

if [[ "$TARGET" == "unit" ]]; then
    exec ./gradlew "${UNIT_TASKS[@]}" --continue "$@"
elif [[ "$TARGET" == "full" ]]; then
    exec ./gradlew jvmTest --continue "$@"
elif all_tokens_are_suites "$TARGET"; then
    exec ./gradlew :testing:test "-Pfe8.suite=$TARGET" "$@"
fi

# Collect one or more class/pattern args (before any Gradle flag `-...` or task `:...`).
TARGETS=("$TARGET")
GRADLE_ARGS=()
while [[ "$#" -gt 0 ]]; do
    case "$1" in
        -*|:*)
            GRADLE_ARGS+=("$@")
            break
            ;;
        *)
            TARGETS+=("$1")
            shift
            ;;
    esac
done

# Locate matching test files across modules so unrelated modules aren't invoked.
ARGS=()
while IFS= read -r line; do
    [[ -n "$line" ]] && ARGS+=("$line")
done < <(python3 - "${TARGETS[@]}" <<'PY'
import fnmatch, glob, os, sys

targets = sys.argv[1:]
roots = [
    ("testing/src/test", ":testing:test"),
    ("tools/extract/src/test", ":tools:extract:test"),
]
for mod_dir in glob.glob("gba/*") + glob.glob("engine/*") + ["game"]:
    test_dir = f"{mod_dir}/src/jvmTest"
    if os.path.isdir(test_dir):
        roots.append((test_dir, ":" + mod_dir.replace("/", ":") + ":jvmTest"))

task_patterns = {}
unmatched = []
for t in targets:
    stem_query = t.split(".")[-1]
    if "*" not in stem_query and "?" not in stem_query:
        stem_query = f"*{stem_query}*"
    pat = t if ("*" in t or "." in t) else f"*{t}*"
    matched_any = False
    for src_dir, task in roots:
        for path in glob.glob(f"{src_dir}/**/*.kt", recursive=True):
            stem = os.path.splitext(os.path.basename(path))[0]
            if fnmatch.fnmatchcase(stem.lower(), stem_query.lower()):
                task_patterns.setdefault(task, []).append(pat)
                matched_any = True
                break
    if not matched_any:
        unmatched.append(pat)

for pat in unmatched:
    task_patterns.setdefault(":game:jvmTest", []).append(pat)
    task_patterns.setdefault(":testing:test", []).append(pat)

for task, pats in task_patterns.items():
    print(task)
    for pat in pats:
        print("--tests")
        print(pat)
PY
)

exec ./gradlew "${ARGS[@]}" "${GRADLE_ARGS[@]}"
