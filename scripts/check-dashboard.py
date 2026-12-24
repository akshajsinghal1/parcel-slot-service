"""Checks that every line of the Grafana dashboard has data, by sending Grafana the panels' own queries.

Start the observability profile, send some traffic, then:  python3 scripts/check-dashboard.py [minutes]
Prints the highest value of every line and fails if a panel has none, or only zeros.
"""
import json
import pathlib
import sys
import urllib.request

GRAFANA = "http://localhost:3001"
MINUTES = int(sys.argv[1]) if len(sys.argv) > 1 else 5
FILE = pathlib.Path(__file__).parent.parent / "observability/grafana/dashboards/parcel-slot-service.json"


def call(path, body=None):
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(GRAFANA + path, data, {"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)


def lines(panel):
    """(legend, highest value) for every line the panel draws."""
    queries = [{**target, "datasource": panel["datasource"], "range": True, "instant": False,
                "intervalMs": 5000, "maxDataPoints": 500} for target in panel["targets"]]
    answer = call("/api/ds/query", {"queries": queries, "from": f"now-{MINUTES}m", "to": "now"})
    for ref, result in answer["results"].items():
        if result.get("error"):
            yield f"query {ref} failed: {result['error']}", None
        for frame in result.get("frames", []):
            field = frame["schema"]["fields"][-1]
            name = field.get("config", {}).get("displayNameFromDS") or field["name"]
            numbers = [value for value in (frame["data"]["values"] or [[]])[-1] if value is not None]
            if numbers:
                yield name, max(numbers)


found = call("/api/search?query=Parcel")
print("Grafana lists:", [item["title"] for item in found])
problems = [] if any(item.get("uid") == "parcel-slot-service" for item in found) else ["dashboard not loaded"]

for panel in json.loads(FILE.read_text(encoding="utf-8"))["panels"]:
    drawn = list(lines(panel))
    print(f"\n{panel['title']}")
    for name, highest in drawn:
        print(f"  {name}: {highest if highest is None else format(highest, '.4g')}")
    if not any(highest for _, highest in drawn):
        problems.append(f"no data: {panel['title']}")

print("\n" + ("\n".join(problems) or "Every panel has data"))
sys.exit(bool(problems))
