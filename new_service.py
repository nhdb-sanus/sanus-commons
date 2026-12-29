"""Creates a complete microservice from template/.

python new_service.py <folder> --service did-ssi-service --element DidDocument --port 8090 --description "..."
"""
import argparse
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent


def main() -> int:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("target", type=Path)
    p.add_argument("--service", required=True)
    p.add_argument("--element", required=True, help="singular Java name, for example DidDocument")
    p.add_argument("--port", required=True, type=int)
    p.add_argument("--description", required=True)
    a = p.parse_args()
    if not re.fullmatch(r"[a-z][a-z0-9]*(-[a-z0-9]+)+", a.service) or not re.fullmatch(r"([A-Z][a-z0-9]+)+", a.element):
        return fail("Expected: --service my-service, --element MyElement")
    if re.search(r"[<>&]", a.description) or not 1024 <= a.port <= 65535:
        return fail("Description without < > &, port from 1024 to 65535")

    words = re.findall(r"[A-Z][a-z0-9]+", a.element)
    kebab = "-".join(words).lower()
    pom = (HERE / "pom.xml").read_text(encoding="utf-8")
    values = {
        "service": a.service,
        "Service": "".join(w.capitalize() for w in a.service.split("-")),
        "package": a.service.replace("-", ""),
        "database": a.service.removesuffix("-service").replace("-", "_"),
        "topic": a.service.removesuffix("-service") + "." + kebab,
        "Element": a.element,
        "ELEMENT": "_".join(words).upper(),
        # Table, file and configuration name: a single word, valid everywhere.
        "element": "".join(words).lower(),
        "path": kebab + "s",
        "port": str(a.port),
        "description": a.description,
        "commons": re.search(r"<artifactId>sanus-commons</artifactId>\s*<version>([^<]+)", pom).group(1),
    }

    def fill(text: str) -> str:
        return re.sub(r"@(\w+)@", lambda m: values.get(m.group(1), m.group(0)), text)

    files = [(f, a.target / fill(f.relative_to(HERE / "template").as_posix())) for f in sorted((HERE / "template").rglob("*")) if f.is_file()]
    present = [str(d) for _, d in files if d.exists()]
    if present:
        return fail("Already there, nothing written: " + ", ".join(present))
    for source, destination in files:
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(fill(source.read_text(encoding="utf-8")), encoding="utf-8", newline="\n")
    print(f"{len(files)} files in {a.target}")
    return 0


def fail(message: str) -> int:
    print(message, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main())
