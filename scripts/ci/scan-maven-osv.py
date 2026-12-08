"""Report advisories for the resolved Android release Maven dependencies."""

import json
from pathlib import Path
import sys
from urllib.request import Request, urlopen


def scan(coordinates: list[str]) -> list[dict]:
    if not coordinates:
        raise ValueError("The dependency inventory is empty")

    queries = []
    for coordinate in coordinates:
        group, artifact, version = coordinate.split(":")
        queries.append(
            {"package": {"ecosystem": "Maven", "name": f"{group}:{artifact}"}, "version": version}
        )
    pending = list(range(len(queries)))
    advisories = [set() for _ in queries]
    while pending:
        batch = {"queries": [queries[index] for index in pending]}
        request = Request(
            "https://api.osv.dev/v1/querybatch",
            data=json.dumps(batch).encode(),
            headers={"Content-Type": "application/json", "User-Agent": "Agent-Studio-CI"},
            method="POST",
        )
        with urlopen(request, timeout=45) as response:
            results = json.load(response)["results"]
        if len(results) != len(pending):
            raise ValueError("OSV returned an incomplete dependency report")
        next_batch = []
        for index, result in zip(pending, results):
            advisories[index].update(advisory["id"] for advisory in result.get("vulns", []))
            next_token = result.get("next_page_token")
            if next_token:
                if next_token == queries[index].get("page_token"):
                    raise ValueError("OSV returned a repeated page token")
                queries[index]["page_token"] = next_token
                next_batch.append(index)
        pending = next_batch
    return [
        {"coordinate": coordinate, "advisories": sorted(ids)}
        for coordinate, ids in zip(coordinates, advisories)
    ]


if __name__ == "__main__":
    inventory = Path(sys.argv[1])
    report = Path(sys.argv[2])
    results = scan(inventory.read_text(encoding="utf-8").splitlines())
    report.write_text(json.dumps(results, indent=2) + "\n", encoding="utf-8")
    affected = [item for item in results if item["advisories"]]
    print(f"OSV scanned {len(results)} resolved Maven dependencies.")
    for item in affected:
        print(f"{item['coordinate']}  {', '.join(item['advisories'])}")
    print(f"Dependencies with advisories: {len(affected)}")
