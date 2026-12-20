import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import unittest
import zipfile


ROOT = Path(__file__).resolve().parent.parent
BASH = shutil.which("bash")


class ComposeSearchConfigTest(unittest.TestCase):
    def compose_config(self, name):
        env = os.environ.copy()
        env.update({
            "ES_HOST": "elasticsearch",
            "ES_PORT": "19288",
            "ES_BACKEND_PORT": "9200",
            "ES_INDEX_NAME": "test_search",
        })
        result = subprocess.run(
            ["docker", "compose", "--env-file", "deploy/.env.example",
             "-f", f"deploy/{name}", "config", "--format", "json"],
            cwd=ROOT, env=env, check=True, capture_output=True, text=True,
        )
        return json.loads(result.stdout)

    def test_online_and_offline_search_configuration(self):
        for name in ("docker-compose.yml", "docker-compose.offline.yml"):
            with self.subTest(compose=name):
                config = self.compose_config(name)
                services = config["services"]
                search = services["elasticsearch"]
                backend = services["backend"]
                self.assertEqual(search["image"], "aireview-elasticsearch:8.13.4")
                self.assertTrue(any(
                    port["target"] == 9200 and str(port["published"]) == "19288"
                    for port in search["ports"]
                ))
                self.assertTrue(any(
                    volume["source"] == "es-data" and volume["target"] == "/usr/share/elasticsearch/data"
                    for volume in search["volumes"]
                ))
                self.assertEqual(backend["environment"]["ES_HOST"], "elasticsearch")
                self.assertEqual(str(backend["environment"]["ES_PORT"]), "9200")
                self.assertEqual(backend["environment"]["ES_INDEX_NAME"], "test_search")
                self.assertEqual(backend["depends_on"]["elasticsearch"]["condition"], "service_healthy")
                if name.endswith(".offline.yml"):
                    self.assertNotIn("build", search)

    def test_online_and_offline_persist_default_attachment_directory(self):
        for name in ("docker-compose.yml", "docker-compose.offline.yml"):
            with self.subTest(compose=name):
                config = self.compose_config(name)
                self.assertIn("attachment-data", config["volumes"])
                self.assertTrue(any(
                    volume["source"] == "attachment-data"
                    and volume["target"] == "/app/data/attachments"
                    for volume in config["services"]["backend"]["volumes"]
                ))

    def test_nginx_upload_limits_cover_backend_file_limits(self):
        config = (ROOT / "frontend" / "nginx.conf").read_text(encoding="utf-8")
        for endpoint, minimum in (("attachments", 201), ("documents", 3), ("chat/transcribe", 11)):
            with self.subTest(endpoint=endpoint):
                match = re.search(
                    rf"location\s*=\s*/api/{endpoint}\s*\{{([^}}]*)\}}", config
                )
                self.assertIsNotNone(match)
                block = match.group(1)
                limit = re.search(r"client_max_body_size\s+(\d+)m\s*;", block)
                self.assertIsNotNone(limit)
                self.assertGreaterEqual(int(limit.group(1)), minimum)
                self.assertIn("proxy_pass http://backend:8080;", block)


@unittest.skipUnless(BASH, "bash is required for offline bundle tests")
class OfflineBundleTest(unittest.TestCase):
    def test_bundle_includes_search_image_and_rejects_unsafe_version(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name in (
                "deploy/build-offline-bundle.sh",
                "deploy/docker-compose.offline.yml",
                "deploy/.env.example",
                "docs/sql/schema.sql",
            ):
                target = root / name
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(ROOT / name, target)
            bin_dir = root / "fake-bin"
            bin_dir.mkdir()
            docker = bin_dir / "docker"
            docker.write_text(
                "#!/usr/bin/env bash\n"
                "printf '%s\\n' \"$*\" >> docker-calls.log\n"
                "case \"$1\" in\n"
                "  info|compose|image) exit 0 ;;\n"
                "  save) printf 'fake image' ;;\n"
                "  inspect) printf 'sha256:0123456789abcdef\\n' ;;\n"
                "  *) exit 1 ;;\n"
                "esac\n",
                encoding="utf-8",
            )
            docker.chmod(0o755)
            env = os.environ.copy()
            env["PATH"] = str(bin_dir) + os.pathsep + env["PATH"]
            command = [BASH, (root / "deploy/build-offline-bundle.sh").as_posix()]
            invalid = subprocess.run(
                command + ["../outside"], cwd=root, env=env, capture_output=True,
            )
            self.assertNotEqual(invalid.returncode, 0)
            self.assertFalse((root / "docker-calls.log").exists())

            result = subprocess.run(
                command + ["test"], cwd=root, env=env, capture_output=True,
                text=True, encoding="utf-8", errors="replace",
            )
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            calls = (root / "docker-calls.log").read_text(encoding="utf-8")
            self.assertIn("build backend frontend elasticsearch", calls)
            self.assertIn("save aireview-elasticsearch:8.13.4", calls)
            archive = root / "dist/offline/AI_Review-offline-test.zip"
            with zipfile.ZipFile(archive) as bundle:
                self.assertIn(
                    "AI_Review-offline-test/images/aireview-elasticsearch_8.13.4.tar.gz",
                    bundle.namelist(),
                )
                readme = bundle.read("AI_Review-offline-test/README.md").decode("utf-8")
                self.assertIn("attachment-data", readme)
                self.assertIn("/app/data/attachments", readme)


if __name__ == "__main__":
    unittest.main()
