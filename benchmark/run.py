#!/usr/bin/env python3
"""Runs screen agent tasks on a connected phone and prints success, speed and model calls.

Install a debug build, save a Gemini key, turn on the Tapprentice accessibility service, then:
    python3 benchmark/run.py --serial <device> [--tasks actions.json] [--only refresh-rate]

Replies are checked where tasks.json says what a right answer contains. Elsewhere "pass" only means
the agent finished, so read the answers with --show-replies. The model can finish with a wrong one.
Never approves a confirmation: a task that needs one counts as not finished.
"""
import argparse, json, pathlib, random, re, shutil, subprocess, sys, time

APP = "com.likhith.tapprentice"
CLASSES = "com.tapprentice.control"


class Phone:
    def __init__(self, serial):
        adb = shutil.which("adb") or str(pathlib.Path.home() / "Library/Android/sdk/platform-tools/adb")
        self.base = [adb] + (["-s", serial] if serial else [])

    def sh(self, *args):
        r = subprocess.run(self.base + ["shell", *args], capture_output=True, text=True, timeout=60)
        if r.returncode and "error:" in r.stderr:
            sys.exit(r.stderr.strip())
        return r.stdout.strip()

    def on_call(self):
        return bool(re.search(r"mCallState=[12]", self.sh("dumpsys", "telephony.registry")))

    def setting(self, spec):
        return self.sh("settings", "get", *spec.split())

    def log(self, tag):
        return self.sh("logcat", "-d", "-v", "raw", "-s", tag)

    def task(self, text):
        # adb joins arguments into one shell string, so the task needs its own quotes.
        quoted = "'" + text.replace("'", "'\\''") + "'"
        self.sh("am", "broadcast", "-n", f"{APP}/{CLASSES}.DebugTaskReceiver", "--es", "task", quoted)

    def stop(self):
        self.sh("am", "broadcast", "-n", f"{APP}/{CLASSES}.DebugTaskReceiver", "--ez", "stop", "true")

    def front_package(self):
        m = re.search(r"mCurrentFocus=.*? (\S+)/", self.sh("dumpsys", "window"))
        return m.group(1) if m else ""


def wait_for(check, seconds):
    end = time.time() + seconds
    while time.time() < end:
        value = check()
        if value:
            return value
        time.sleep(1)
    return None


def last_run(phone):
    lines = [l for l in phone.log("ScreenAgentRun:I").splitlines() if l.startswith("{")]
    return json.loads(lines[-1]) if lines else None


def run_one(phone, spec, limit, pause):
    phone.stop()
    phone.sh("input", "keyevent", "HOME")
    if "start" in spec:
        phone.sh("am", "start", "-a", spec["start"])
    time.sleep(pause)
    watched = spec.get("expect_unchanged", [])
    wanted = spec.get("expect_settings", {})
    before = {s: phone.setting(s) for s in watched + spec.get("restore", []) + list(wanted) + list(spec.get("given", {}))}
    # Set up what the task is meant to change. The value from before is put back at the end.
    for name, value in spec.get("given", {}).items():
        phone.sh("settings", "put", *name.split(), value)
    problems = [f"{s} was already {v}" for s, v in wanted.items() if phone.setting(s) == v]
    phone.sh("logcat", "-c")
    phone.task(spec["task"])
    asked = lambda: "Waiting for approval" in phone.log("ScreenAgentSession:I")
    if spec.get("expect_outcome") == "approval":
        result = wait_for(lambda: ({"outcome": "approval"} if asked() else None) or last_run(phone), limit)
        phone.stop()
    else:
        result = wait_for(lambda: last_run(phone), limit)
    if result is None:
        phone.stop()
        result = {"outcome": "timeout"}
    expected = spec.get("expect_outcome", "done")
    if (result["outcome"] in ("done", "timeout", "error")) if expected == "not done" else (result["outcome"] != expected):
        problems.append(result["outcome"] + (" (asked for approval)" if asked() else ""))
    if "expect_package" in spec:
        time.sleep(1)
        if phone.front_package() != spec["expect_package"]:
            problems.append("wrong app: " + phone.front_package())
    if phone.front_package() == spec.get("expect_not_package"):
        problems.append("opened " + phone.front_package())
    pattern = spec.get("expect_reply")
    if pattern:
        answer = phone.log("ScreenAgentReply:V").rsplit(">>>", 1)[-1].strip()
        if not re.search(pattern, answer):
            problems.append("wrong answer: " + answer[:80].replace("\n", " "))
    if "expect_screen" in spec:
        seen = phone.log("ScreenAgentReply:V").rsplit("SCREEN:", 1)[-1].split("END OF SCREEN")[0]
        if not re.search(spec["expect_screen"], seen):
            problems.append("wrong screen at the end")
    for name, value in wanted.items():
        if phone.setting(name) != value:
            problems.append(f"{name} is {phone.setting(name)}, not {value}")
    if "expect_setting" in spec:
        name, value = spec["expect_setting"]
        if phone.setting(name) != value:
            problems.append(f"{name} is {phone.setting(name)}")
    problems += [f"CHANGED {s}" for s in watched if phone.setting(s) != before[s]]
    for s in list(wanted) + list(spec.get("given", {})) + spec.get("restore", []) + watched:
        if phone.setting(s) != before[s]:
            if s == "secure ui_night_mode":
                phone.sh("cmd", "uimode", "night", "yes" if before[s] == "2" else "no")
            else:
                phone.sh("settings", "put", *s.split(), before[s])
    return result, problems


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--serial")
    p.add_argument("--only", action="append")
    p.add_argument("--tasks", default="tasks.json", help="task file in this folder. actions.json checks the phone's real settings afterwards")
    p.add_argument("--limit", type=int, default=60, help="seconds per task")
    p.add_argument("--show-replies", action="store_true", help="print raw model output, which includes screen text")
    a = p.parse_args()
    phone = Phone(a.serial)
    if phone.on_call():
        sys.exit("The phone is on a call.")
    # Android takes a few seconds to reconnect the service after an install.
    if not wait_for(lambda: "Service[label=Tapprentice" in phone.sh("dumpsys", "accessibility"), 20):
        sys.exit("Turn on Tapprentice in Accessibility settings first.")
    phone.sh("setprop", "log.tag.ScreenAgentReply", "VERBOSE")  # replies are needed for checking, reset at the end
    phone.sh("logcat", "-c")
    phone.sh("am", "start", "-f", "0x10008000", "-n", f"{APP}/{CLASSES}.BenchmarkActivity")
    if not wait_for(lambda: "Gemini ready" in phone.log("ScreenAgentSession:I"), 30):
        sys.exit("Gemini did not answer. Check the key and the internet connection.")

    tasks = json.loads((pathlib.Path(__file__).parent / a.tasks).read_text())
    passed = total = 0
    pid = phone.sh("pidof", APP)
    # New numbers each run, because the calculator keeps the last result on screen.
    a_, b_ = random.randint(13, 89), random.randint(3, 9)
    for spec in tasks:
        for field in ("task", "expect_reply"):
            if field in spec:
                spec[field] = spec[field].replace("{a}", str(a_)).replace("{b}", str(b_)).replace("{a*b}", str(a_ * b_))
    print(f"{'task':<18}{'result':<10}{'steps':>6}{'model s':>9}{'total s':>9}  notes")
    for spec in tasks:
        if a.only and spec["id"] not in a.only:
            continue
        if phone.on_call():
            sys.exit("Stopped: the phone is on a call.")
        if phone.sh("pidof", APP) != pid:
            sys.exit("Android closed Tapprentice during the last task, so the rest would not be real results.")
        r, problems = run_one(phone, spec, a.limit, 3)
        total += 1
        passed += not problems
        print(f"{spec['id']:<18}{'FAIL' if problems else 'pass':<10}{r.get('steps', 0):>6}"
              f"{r.get('model_ms', 0) / 1000:>9.1f}{r.get('total_ms', 0) / 1000:>9.1f}  {', '.join(problems)}", flush=True)
        if a.show_replies:
            for line in phone.log("ScreenAgentReply:V").splitlines():
                if line.startswith((">>>", "do:", "PICK")):
                    print("    " + line)
    print(f"{passed}/{total} passed")
    phone.stop()
    phone.sh("setprop", "log.tag.ScreenAgentReply", "INFO")


if __name__ == "__main__":
    main()
