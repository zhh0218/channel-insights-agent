"""Exercise release/restore state transitions with real files and fake container commands."""
from pathlib import Path
import sys
import tempfile
from unittest import TestCase, main
from unittest.mock import patch

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root / "deploy"))
import pilot


class TestPilot(TestCase):
    def test_model_selection_uses_no_credential_mount_for_local_calls(self):
        image="example.org/repo@sha256:"+"a"*64
        with patch.dict(pilot.os.environ,{"PILOT_INTENT_MODE":"openai",
                  "PILOT_MODEL_URL":"https://model.example.org/v1","OPENAI_API_KEY":"never-saved"}):
            cloud=pilot.settings(root,"version",image)
            self.assertEqual(cloud["PILOT_MODEL_CONFIG"],str(root/"model"))
            self.assertNotIn("never-saved",str(cloud))
            pilot.os.environ["PILOT_MODEL_URL"]="http://host.docker.internal:18183/v1"
            local=pilot.settings(root,"version",image)
            self.assertEqual(local["PILOT_MODEL_CONFIG"],str(root/"empty"))
            pilot.os.environ["PILOT_MODEL_URL"]="https://user@example.org/v1"
            with self.assertRaises(ValueError): pilot.settings(root,"version",image)

    def test_switch(self):
        (root / ".state").mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(dir=root / ".state") as temp, \
                patch.object(pilot,"compose") as commands, patch.object(pilot,"ready") as ready, \
                patch.object(pilot.os,"chown",create=True):
            tmp=Path(temp)
            def config(tag):
                return pilot.settings(tmp,tag,"example.org/repo@sha256:"+tag[0]*64)
            a,b,c=map(config,["a1","b2","c3"])
            pilot.switch(tmp,a,"activate")
            original=tmp/"a1/state/workspace.mv.db"
            original.write_bytes(b"before")
            pilot.switch(tmp,b,"activate")
            clone=tmp/"b2/state/workspace.mv.db"
            self.assertEqual(clone.read_bytes(),original.read_bytes())
            clone.write_bytes(b"changed")
            self.assertEqual(original.read_bytes(),b"before")
            with self.assertRaises(RuntimeError): pilot.switch(tmp,a,"rollback")
            with self.assertRaises(FileExistsError): pilot.switch(tmp,b,"activate")
            pilot.switch(tmp,a,"rollback",True)
            self.assertEqual(clone.read_bytes(),b"changed")
            self.assertEqual(pilot.json.loads((tmp/"active.json").read_text()),a)
            ready.side_effect=[RuntimeError("readiness"),None]
            with self.assertRaisesRegex(RuntimeError,"readiness"): pilot.switch(tmp,c,"activate")
            self.assertEqual(commands.call_args.args[:2],(a,"up"))
            self.assertEqual(pilot.json.loads((tmp/"active.json").read_text()),a)
            self.assertEqual(original.read_bytes(),b"before")
            self.assertTrue(clone.is_file())


if __name__=="__main__":
    main()
