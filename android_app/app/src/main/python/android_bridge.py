import json
import os
from pathlib import Path

_BASE = Path(__file__).resolve().parent
_PRIVATE = None
_gemini = None
_agent = None


def initialize(app_files_dir):
    global _PRIVATE, _gemini, _agent

    _PRIVATE = Path(app_files_dir)
    config_dir = _PRIVATE / "config"
    projects_dir = _PRIVATE / "JarvisProjects"

    config_dir.mkdir(parents=True, exist_ok=True)
    projects_dir.mkdir(parents=True, exist_ok=True)

    os.environ["JARVIS_PROJECTS_DIR"] = str(projects_dir)

    import core.gemini as gemini
    gemini._KEY_FILE = config_dir / "api_keys.json"
    _gemini = gemini

    import actions.dev_agent as agent
    agent.PROJECTS_DIR = projects_dir
    _agent = agent

    return "JARVIS ANDROID ENGINE READY"


def configure_api_key(key):
    if _PRIVATE is None:
        return "ERROR: Initialize JARVIS first."

    key = str(key).strip()
    if not key:
        return "ERROR: API key is empty."

    path = _PRIVATE / "config" / "api_keys.json"
    path.write_text(
        json.dumps({"gemini_api_key": key}),
        encoding="utf-8"
    )

    if _gemini:
        _gemini.api_key(refresh=True)

    return "Gemini API key saved in private app storage."


def run_dev_agent(description, mode="build", folder="", language="python",
                  project_name=""):
    if _agent is None:
        return "ERROR: JARVIS is not initialized."

    parameters = {
        "description": str(description),
        "mode": str(mode),
        "folder": str(folder),
        "language": str(language),
        "project_name": str(project_name),
    }
    return _agent.dev_agent(parameters)


def get_agent_status():
    if _agent is None:
        return "JARVIS is not initialized."
    return _agent.dev_agent({"mode": "status"})


def health_check():
    return "JARVIS PYTHON ENGINE ONLINE | Mark-LVIII"
