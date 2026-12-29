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
# Check lightweight and repaired imports first, then run the remaining editors.
first = "vsd pub wpd wps word excel powerpoint odt ods odp odg rtf pages xml".split()
if len(sys.argv)!=2: tools.sort(key=lambda name: (name.split("-")[0] not in first, not name.endswith("-to-pdf"),name))
for i in range(0, len(tools), 6):
    print(",".join(tools[i:i+6]))
