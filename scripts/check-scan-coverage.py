"""Fail closed when a successful scanner command did not inspect the built dependencies or reports any HIGH/CRITICAL issue."""
import json
from pathlib import Path
import sys

reports = sys.argv[1:] or ["backend/target/trivy-sbom.json", "backend/target/trivy-jar.json"]
required = {
    "tools.jackson.core:jackson-core": "3.1.9",
    "tools.jackson.core:jackson-databind": "3.1.9",
    "org.apache.tomcat.embed:tomcat-embed-core": "11.0.30",
    "org.springframework:spring-webmvc": "7.0.12",
    "org.springframework.boot:spring-boot-autoconfigure": "4.1.4",
}
application = "pkg:maven/cn.workbench/task-workbench@1.5.0-SNAPSHOT"
subcomponent = "pkg:maven/org.springframework/spring-webmvc@7.0.12"

for report in reports:
    document = json.loads(Path(report).read_text(encoding="utf-8-sig"))
    packages = [p for r in document.get("Results", []) for p in r.get("Packages", [])]
    found = {(p.get("Name"), p.get("Version")) for p in packages}
    missing = [(name, version) for name, version in required.items() if (name, version) not in found]
    if missing or len(found) < 50:
        raise SystemExit(f"FAIL: {report}: {len(found)} components, missing required dependency versions: {missing}")
    purls = {p.get("Identifier", {}).get("PURL", "").split("?")[0] for p in packages}
    if application not in purls or subcomponent not in purls:
        raise SystemExit(f"FAIL: {report}: exact application/Spring component identities not established")
    for result in document.get("Results", []):
        for finding in result.get("Vulnerabilities", []):
            if finding.get("Severity") in {"HIGH", "CRITICAL"}:
                raise SystemExit(f"FAIL: {report}: blocking {finding.get('Severity')} {finding.get('VulnerabilityID')} in {finding.get('PkgName')}")
    print(f"PASS: {report}: {len(found)} components and required patched versions inspected (zero VEX exemptions)")
