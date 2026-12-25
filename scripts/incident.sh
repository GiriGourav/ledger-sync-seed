#!/usr/bin/env bash
# Requires a Git clone with the seed commit and JDK 17 or newer.
set -euo pipefail
cd "$(dirname "$0")/.."
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
file=src/main/java/in/simplifymoney/ledgersync/parse/Amounts.java
cat > "$work/Probe.java" <<'JAVA'
import in.simplifymoney.ledgersync.parse.Amounts;
import in.simplifymoney.ledgersync.ingest.IngestService;
import in.simplifymoney.ledgersync.parse.Parsers;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.regex.Pattern;
class Probe {
    public static void main(String[] args) throws Exception {
        String log = Files.readString(Path.of("incident/app.log"));
        var input = Pattern.compile("body_head=\"([^\"]+)\"").matcher(log);
        if (!input.find()) throw new IllegalStateException("incident sample missing");
        System.err.println(args[0] + " extracted " + Amounts.first(input.group(1)));
        var parsers = new Parsers();
        for (var m : IngestService.readCorpus(Path.of("fixtures/corpus-a.jsonl"))) {
            parsers.parse(m).ifPresent(t -> System.out.printf("%s\t%s\t%s\t%s\t%s\t%s%n",
                    m.messageId(), t.accountLast4(), t.occurredAt(), t.direction(), t.amount(), t.merchant()));
        }
    }
}
JAVA
# Use the original supporting parsers for both runs to isolate this one change.
git archive 451d935a160cf307dcd1199d4236da3249e39d6a src/main/java | tar -x -C "$work"
for version in before after; do
    if [ "$version" = after ]; then cp "$file" "$work/$file"; fi
    javac --release 17 -d "$work/classes" $(find "$work/src/main/java" -name '*.java') "$work/Probe.java"
    java -cp "$work/classes" Probe "$version" > "$work/$version"
done
python3 - "$work" <<'PY'
import sys
from pathlib import Path
def load(name):
    lines = (Path(sys.argv[1]) / name).read_text().splitlines()
    return {fields[0]:fields[1:] for line in lines if (fields := line.split("\t"))}
before, after = load("before"), load("after")
changed = [tuple(after[k]) for k in before.keys() & after.keys() if before[k] != after[k]]
print("Changed uploads", len(changed), "distinct changed bank events", len(set(changed)))
print("Newly parsed", len(after.keys()-before.keys()), "dropped", len(before.keys()-after.keys()))
PY
