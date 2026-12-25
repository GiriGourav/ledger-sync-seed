"""Insert only measured MongoDB execution statistics into the README."""
from pathlib import Path
import re
import sys

stats = Path(sys.argv[1]).read_text()
rows = re.findall(r"^(month|totals|message) totalDocsExamined=(\d+) nReturned=(\d+)\s*$", stats, re.M)
if sorted(k for k, _, _ in rows) != ["message", "month", "totals"]:
    raise SystemExit("Expected one complete explain result per query")
labels = {"month": "Account month", "totals": "Category totals", "message": "Source message"}
table = ["| Query | Documents examined | Returned |", "|---|---:|---:|"]
for key, examined, returned in rows:
    if int(returned) < 1:
        raise SystemExit("Benchmark must query a populated key")
    table.append(f"| {labels[key]} | {examined} | {returned} |")
readme = Path(__file__).resolve().parents[1] / "README.md"
start = "<!-- benchmark-start -->"
end = "<!-- benchmark-end -->"
content = readme.read_text()
if content.count(start) != 1 or content.count(end) != 1:
    raise SystemExit("Missing README benchmark section")
readme.write_text(content.split(start)[0] + start + "\n" + "\n".join(table)
                  + "\n" + end + content.split(end)[1])
