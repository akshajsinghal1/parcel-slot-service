"""Puts the app in Kubernetes through a rush hour and reports what the autoscaler does.

Needs the stack from k8s/overlays/ci and metrics-server in the current cluster:  python3 scripts/test-autoscaling.py
Fails if a request fails or gets a wrong answer, if no copies are added or removed, if a deployment cuts their
number during the rush, or if a slot is overbooked or miscounted.
"""
import csv
import json
import os
import pathlib
import re
import subprocess
import sys
import threading
import time

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = pathlib.Path(os.environ.get("OUT", "autoscaling-results"))
RUSH = int(os.environ.get("RUSH", 1000))   # requests per second
QUIET = 50
APP = "parcel-slot-service"

PHASES = [
    {"name": "quiet", "seconds": 60, "from": QUIET, "to": QUIET},
    {"name": "ramp", "seconds": 120, "from": QUIET, "to": RUSH},
    {"name": "rush", "seconds": 180, "from": RUSH, "to": RUSH},
    {"name": "deploy", "seconds": 180, "from": RUSH, "to": RUSH},   # a new version goes out during the rush
    {"name": "quiet-again", "seconds": 480, "from": QUIET, "to": QUIET},   # Kubernetes waits 5 minutes before it removes copies
]

LOAD_POD = {
    "apiVersion": "v1", "kind": "Pod", "metadata": {"name": "load"},
    "spec": {
        "restartPolicy": "Never",
        "volumes": [{"name": "scripts", "configMap": {"name": "load-scripts"}}, {"name": "results", "emptyDir": {}}],
        "containers": [
            {"name": "k6", "image": "grafana/k6:2.3.0",
             "args": ["run", "--quiet", "--summary-export=/results/summary.json", "/scripts/rush-hour.js"],
             "env": [{"name": "BASE_URL", "value": f"http://{APP}"}, {"name": "PHASES", "value": json.dumps(PHASES)}],
             "volumeMounts": [{"name": "scripts", "mountPath": "/scripts"}, {"name": "results", "mountPath": "/results"}]},
            # Keeps running after k6 ends, so that its results can be read.
            {"name": "reader", "image": "redis:8.8-alpine", "command": ["sleep", "7200"],
             "volumeMounts": [{"name": "results", "mountPath": "/results"}]},
        ],
    },
}


def run(*command, stdin=None, check=True):
    done = subprocess.run(command, input=stdin, capture_output=True, text=True)
    if check and done.returncode:
        sys.exit(f"{' '.join(command)} failed:\n{done.stdout}{done.stderr}")
    return done.stdout


def kubectl(*args, **options):
    return run("kubectl", "-n", "parcel-slots", *args, **options)


def log(text):
    print(time.strftime("%H:%M:%S", time.gmtime()), text, flush=True)


def autoscaler():
    """(CPU as % of what the copies request, copies wanted)"""
    status = json.loads(kubectl("get", "hpa", APP, "-o", "json")).get("status", {})
    metrics = status.get("currentMetrics") or [{}]
    return metrics[0].get("resource", {}).get("current", {}).get("averageUtilization"), status.get("desiredReplicas", 0)


def copies():
    """(wanted, ready)"""
    deployment = json.loads(kubectl("get", "deployment", APP, "-o", "json"))
    return deployment["spec"]["replicas"], deployment.get("status", {}).get("readyReplicas", 0)


def k6_ended():
    pod = json.loads(kubectl("get", "pod", "load", "-o", "json"))
    return any(c["name"] == "k6" and "terminated" in c["state"] for c in pod["status"].get("containerStatuses", []))


def wait_for_a_calm_start():
    """Java needs a lot of CPU to start, so the autoscaler can add copies before any traffic arrives."""
    log("Waiting until the app runs on 2 copies and below its CPU target")
    calm = 0
    for _ in range(120):
        cpu, wanted = autoscaler()
        calm = calm + 1 if cpu is not None and cpu < 70 and wanted == 2 and copies() == (2, 2) else 0
        if calm == 4:
            return
        time.sleep(5)
    sys.exit("The app did not settle:\n" + kubectl("describe", "hpa", APP))


def start_traffic():
    kubectl("delete", "pod", "load", "--ignore-not-found")
    scripts = kubectl("create", "configmap", "load-scripts", f"--from-file={ROOT / 'load'}", "--dry-run=client", "-o", "yaml")
    kubectl("apply", "-f", "-", stdin=scripts)
    kubectl("apply", "-f", "-", stdin=json.dumps(LOAD_POD))
    for _ in range(300):
        started = re.search(r"traffic starts at (\d+)", kubectl("logs", "load", "-c", "k6", check=False))
        if started:
            return int(started.group(1)) / 1000
        time.sleep(1)
    sys.exit("The load test did not start:\n" + kubectl("describe", "pod", "load") + kubectl("logs", "load", "-c", "k6", check=False))


def watch(start, samples):
    while True:
        try:
            if k6_ended():
                return
            wanted, ready = copies()
            samples.append({"seconds": round(time.time() - start, 1), "cpu": autoscaler()[0], "wanted": wanted, "ready": ready})
        except (SystemExit, ValueError, KeyError) as problem:   # a busy cluster can miss an answer now and then
            log(f"Skipped one sample: {problem}")
        time.sleep(3)


def deploy():
    before = copies()[0]
    run("kubectl", "apply", "-k", str(ROOT / "k8s/overlays/ci"))
    after = copies()[0]
    log(f"Deploying a new version during the rush. Copies wanted before kubectl apply: {before}, after: {after}")
    kubectl("rollout", "restart", f"deployment/{APP}")
    kubectl("rollout", "status", f"deployment/{APP}", "--timeout=6m")
    log(f"The new version runs on all {copies()[1]} copies")
    return before, after


def report(samples, metrics):
    rows, start = [], 0
    for phase in PHASES:
        name, end = phase["name"], start + phase["seconds"]
        ready = [s["ready"] for s in samples if start <= s["seconds"] < end]
        took = metrics[f"http_req_duration{{phase:{name}}}"]
        rows.append({
            "phase": name,
            "requests per second": round(metrics[f"http_reqs{{phase:{name}}}"]["count"] / phase["seconds"]),
            "copies": f"{ready[0]} to {ready[-1]}",
            "median": f"{took['med']:.1f} ms",
            "p95": f"{took['p(95)']:.1f} ms",
            "failed": metrics[f"http_req_failed{{phase:{name}}}"]["passes"],
            # Shoppers k6 could not send in time because the app answered too slowly.
            "not sent": sum(metrics[f"dropped_iterations{{scenario:{name}-{kind}}}"]["count"] for kind in ("browse", "checkout")),
        })
        start = end
    skipped = metrics.get("dropped_iterations", {}).get("count", 0)
    assert sum(row["not sent"] for row in rows) == skipped, f"the phases do not add up to the {skipped} shoppers k6 skipped"
    header = list(rows[0])
    lines = ["| " + " | ".join(header) + " |", "|" + "---|" * len(header)]
    return "\n".join(lines + ["| " + " | ".join(str(value) for value in row.values()) + " |" for row in rows])


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    wait_for_a_calm_start()
    start = start_traffic()
    log(f"Traffic started. The rush has {RUSH} requests per second")
    samples = []
    watcher = threading.Thread(target=watch, args=(start, samples))
    watcher.start()

    names = [phase["name"] for phase in PHASES]
    deploy_at = start + sum(phase["seconds"] for phase in PHASES[:names.index("deploy")])
    time.sleep(max(0, deploy_at - time.time()))
    before, after = deploy()
    watcher.join()

    (OUT / "k6.txt").write_text(kubectl("logs", "load", "-c", "k6"))
    metrics = json.loads(kubectl("exec", "load", "-c", "reader", "--", "cat", "/results/summary.json"))["metrics"]
    (OUT / "summary.json").write_text(json.dumps(metrics, indent=1))
    with open(OUT / "timeline.csv", "w", newline="") as file:
        writer = csv.DictWriter(file, samples[0])
        writer.writeheader()
        writer.writerows(samples)
    events = kubectl("get", "events", "--field-selector", "involvedObject.kind=HorizontalPodAutoscaler", "--sort-by=.lastTimestamp")
    capacity = subprocess.run(
        ["kubectl", "-n", "parcel-slots", "exec", "-i", "mssql-0", "--", "bash", "-c",
         '/opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$MSSQL_SA_PASSWORD" -C -b -d parcelslots -W -s "," -i /dev/stdin'],
        input=(ROOT / "scripts/check-capacity.sql").read_text(), capture_output=True, text=True)
    table = report(samples, metrics)
    text = f"{table}\n\nWhat the autoscaler did:\n\n```\n{events}```\n\nSlots after the test:\n\n```\n{capacity.stdout}{capacity.stderr}```\n"
    (OUT / "report.md").write_text(text)
    print("\n" + text)

    most = max(s["ready"] for s in samples)
    problems = [text for wrong, text in [
        (metrics["http_req_failed"]["passes"] > 0, "some requests failed, see k6.txt"),
        (metrics["checks"]["fails"] > 0, "some answers were wrong, see k6.txt"),
        (most <= 2, "no copies were added"),
        (after < before, f"kubectl apply cut the copies from {before} to {after} during the rush"),
        (samples[-1]["ready"] != 2, f"{samples[-1]['ready']} copies were left at the end instead of 2"),
        (capacity.returncode != 0, "some slots are overbooked or miscounted"),
    ] if wrong]
    sys.exit("Failed: " + ", ".join(problems) if problems else 0)


if __name__ == "__main__":
    main()
