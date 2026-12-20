"""Exercise only the unpacked consumer, never the project's source or Gradle classpath."""
import hashlib
from pathlib import Path
import subprocess
import sys
import tempfile
import zipfile

folder = Path(__file__).resolve().parents[1] / "build/distributions"
archive = max(folder.glob("land-core-*-portable.zip"), key=lambda path: path.stat().st_mtime_ns)
with tempfile.TemporaryDirectory(prefix="land consumer ") as tmp:
    with zipfile.ZipFile(archive) as bundle:
        jars = [name for name in bundle.namelist() if name.endswith(".jar")]
        version = archive.name.removeprefix("land-core-").removesuffix("-portable.zip")
        expected = {f"lib/land-{module}-{version}.jar" for module in ("api", "domain", "core", "memory")}
        if len(jars) != 4 or set(jars) != expected:
            raise ValueError(f"Unexpected portable libraries: {jars}")
        bundle.extractall(tmp)
    subprocess.run([sys.executable, "-I", "tools/check_consumer.py"], cwd=tmp, check=True)
digest = hashlib.sha256(archive.read_bytes()).hexdigest()
archive.with_suffix(".zip.sha256").write_text(f"{digest}  {archive.name}\n", encoding="ascii")
print(f"OK portable archive {archive.name} SHA256 {digest}")
