"""Compile outside Gradle, then run the public expansion contract on java.base only."""
import json
import os
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
libs = root / "lib" if (root / "lib").is_dir() else root / "build/portable/lib"
fixture = json.loads((root / "examples/contracts/expand.json").read_text(encoding="utf-8"))


def flatten(value, key=""):
    if isinstance(value, (dict, list)):
        entries = value.items() if isinstance(value, dict) else enumerate(value)
        for name, item in entries:
            yield from flatten(item, f"{key}.{name}" if key else str(name))
    else:
        yield [key, str(value)]


with tempfile.TemporaryDirectory() as work:
    jars = os.pathsep.join(str(p) for p in sorted(libs.glob("*.jar")))
    source = root / "examples/consumer/Expand.java"
    subprocess.run(["javac", "--release", "21", "-cp", jars, "-d", work, str(source)],
                   cwd=work, check=True)
    args = [s for pair in flatten(fixture) for s in pair]
    subprocess.run(["java", "--limit-modules", "java.base", "-cp",
                    os.pathsep.join([work, jars]), "Expand", *args], cwd=work, check=True)
