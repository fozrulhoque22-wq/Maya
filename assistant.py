import subprocess
import time


def speak(text: str):
    subprocess.run(["termux-tts-speak", "-l", "hi-IN", text], check=False)


def listen_hindi() -> str:
    try:
        res = subprocess.run(
            ["termux-speech-to-text"],
            capture_output=True,
            text=True,
            timeout=25,
            check=False,
        )
        out = res.stdout.strip()
        err = res.stderr.strip()
        if err:
            print(f"[stderr]: {err}")
        if not out:
            print("[debug]: khali output aaya, shayad mic ne kuch nahi pakda")
            return ""
        if "illegal option" in out.lower():
            return ""
        return out
    except subprocess.TimeoutExpired:
        print("[debug]: sunne ka time khatam ho gaya")
        return ""
    except Exception as e:
        print(f"[debug]: error - {e}")
        return ""


def handle_command(cmd_raw: str) -> bool:
    cmd = cmd_raw.strip().lower()

    if cmd in ("hi", "hey", "hello") or any(w in cmd_raw for w in ("हाय", "हैलो", "नमस्ते")):
        speak("हाय! मैं आर्चर हूँ, बताइए मैं क्या मदद करूँ?")
        return True

    if any(w in cmd for w in ("exit", "quit", "stop")) or any(
        w in cmd_raw for w in ("बंद करो", "रुको", "बंद")
    ):
        speak("ठीक है, असिस्टेंट बंद कर रहा हूँ।")
        return False

    if "यूट्यूब" in cmd_raw or "youtube" in cmd:
        speak("यूट्यूब खोल रहा हूँ")
        subprocess.run(
            [
                "am",
                "start",
                "-a",
                "android.intent.action.VIEW",
                "https://www.youtube.com",
            ],
            check=False,
        )
        return True

    if "व्हाट्सएप" in cmd_raw or "whatsapp" in cmd:
        speak("व्हाट्सएप खोल रहा हूँ")
        subprocess.run(
            [
                "monkey",
                "-p",
                "com.whatsapp",
                "-c",
                "android.intent.category.LAUNCHER",
                "1",
            ],
            check=False,
        )
        return True

    speak(f"आपने कहा: {cmd_raw}")
    return True


def main():
    last_heard = ""
    last_time = 0.0
    speak("आर्चर असिस्टेंट तैयार है।")

    while True:
        heard = listen_hindi()
        now = time.time()

        if not heard:
            time.sleep(1.5)
            continue

        if heard.lower() == last_heard.lower() and (now - last_time) < 4.0:
            time.sleep(1.5)
            continue

        last_heard = heard
        last_time = now
        print(f"सुना गया: {heard}")

        should_continue = handle_command(heard)
        if not should_continue:
            break

        time.sleep(1.0)


if __name__ == "__main__":
    main()
