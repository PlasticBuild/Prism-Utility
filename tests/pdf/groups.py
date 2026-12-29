"""Split the catalog into repeatable groups for emulator testing."""
import sys, pathlib, re
tools = re.findall(r'"([a-z0-9-]+)[.]html"', pathlib.Path("java/PdfCatalog.java").read_text())
assert len(tools) == len(set(tools)) == 125
if len(sys.argv) == 3:
    index, count = map(int, sys.argv[1:])
    assert 0 <= index < count
    tools = tools[index::count]
elif len(sys.argv) == 2:
    subset = sys.argv[1].split(",")
    assert set(subset).issubset(tools)
    tools = subset
# Run the biggest office imports last so they can't delay smaller tests.
office = set("word excel powerpoint odt ods odp odg rtf".split())
tools.sort(key=lambda n: (n.split("-")[0] in office, n.startswith("compress-pdf")))
for i in range(0, len(tools), 5):
    print(",".join(tools[i:i+5]))
