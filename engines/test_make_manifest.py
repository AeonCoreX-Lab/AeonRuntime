import hashlib
import json
import os
import tempfile
import unittest

import make_manifest as m

ENV = "UML_REPO=https://github.com/example/linux-um-arm64.git\nUML_COMMIT=0123456789abcdef0123456789abcdef01234567\nNDK_VERSION=android-ndk-r27c\nAPI=30\n"


def make_dir(d, payload=b"binary", env=ENV):
    with open(os.path.join(d, "libaeon_uml.so"), "wb") as fh:
        fh.write(payload)
    if env is not None:
        with open(os.path.join(d, "uml-build.env"), "w") as fh:
            fh.write(env)


class Manifest(unittest.TestCase):
    def test_records_size_hash_and_provenance(self):
        with tempfile.TemporaryDirectory() as d:
            make_dir(d, b"hello engine")
            self.assertEqual(m.main([d, "--built-at", "2026-01-02T03:04:05Z"]), 0)
            data = json.load(open(os.path.join(d, "engines-manifest.json")))
            a = data["artifacts"][0]
            self.assertEqual(data["built_at"], "2026-01-02T03:04:05Z")
            self.assertEqual(a["size"], len(b"hello engine"))
            self.assertEqual(a["sha256"], hashlib.sha256(b"hello engine").hexdigest())
            self.assertEqual(a["source"]["commit"], "0123456789abcdef0123456789abcdef01234567")
            self.assertTrue(a["source"]["archive"].endswith("/archive/0123456789abcdef0123456789abcdef01234567.tar.gz"))
            self.assertNotIn(".git/", a["source"]["archive"])
            self.assertEqual(a["build"]["android_api"], 30)
            self.assertIn("GPL-2.0", a["license"])

    def test_source_offer_names_the_exact_commit_and_hash(self):
        with tempfile.TemporaryDirectory() as d:
            make_dir(d, b"x")
            m.main([d])
            text = open(os.path.join(d, "SOURCE-OFFER.md")).read()
            self.assertIn("0123456789abcdef0123456789abcdef01234567", text)
            self.assertIn(hashlib.sha256(b"x").hexdigest(), text)
            self.assertIn("GPL-2.0", text)

    def test_missing_provenance_or_binary_is_an_error(self):
        with tempfile.TemporaryDirectory() as d:
            make_dir(d, env="UML_REPO=r\n")
            with self.assertRaises(SystemExit):
                m.main([d])
        with tempfile.TemporaryDirectory() as d:
            with open(os.path.join(d, "uml-build.env"), "w") as fh:
                fh.write(ENV)
            with self.assertRaises(SystemExit):
                m.main([d])


if __name__ == "__main__":
    unittest.main()
