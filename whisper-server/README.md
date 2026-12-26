# SubStudio Hosted Whisper Server (Free & Open Source)

SubStudio offloads speech recognition to [`faster-whisper`](https://github.com/SYSTRAN/faster-whisper) with **Silero VAD** voice filtering and **word-level subtitle cue splitting** so your Android device never overheats or runs out of RAM.

Choose **any** of the 3 free hosting options below:

---

## Option 1: Free Hugging Face Spaces (Always-On URL · Recommended)

Best if you want a permanent `https://...hf.space` URL without running a laptop.

1. Go to [huggingface.co/new-space](https://huggingface.co/new-space) and sign in (free account).
2. Name your Space (for example, `substudio-whisper`).
3. Under **Select the Space SDK**, choose **Docker** → **Blank**.
4. Hardware: choose **CPU basic · 16 GB RAM · Free** (good for `tiny`, `base`, and `small` models).
5. Open the **Files** tab in your new Space and upload the 3 files from this `whisper-server/` folder:
   - `Dockerfile`
   - `requirements.txt`
   - `app.py`
6. *(Optional privacy)* Go to **Settings → Variables and secrets → New secret**, set `WHISPER_AUTH_TOKEN` to any passphrase you choose, and optionally `WHISPER_MODEL` (default `small`).
7. Wait ~2–3 minutes until the Space badge turns **Running**.
8. Copy your direct Space URL (`https://<your-username>-substudio-whisper.hf.space`) — **not** `huggingface.co/spaces/...` — and paste it into SubStudio's **Server URL** field, then tap **Test Server**.

---

## Option 2: Free Google Colab T4 GPU (Fastest Accuracy & Speed)

Best when you want `medium` or `large-v3-turbo` accuracy at GPU speed.

1. Open [colab.research.google.com](https://colab.research.google.com) → **New Notebook**.
2. Go to **Runtime → Change runtime type → T4 GPU**.
3. Paste and run this single cell (upload `whisper-server/app.py` first, or upload it via the Colab file sidebar):

```python
!apt-get -qq update && apt-get -qq install -y ffmpeg
!pip install -q fastapi uvicorn python-multipart faster-whisper
!wget -q https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64 -O cloudflared && chmod +x cloudflared

import os, subprocess, time, re

# Optional: set a token before starting if you want authentication
# os.environ["WHISPER_AUTH_TOKEN"] = "my-secret-token"
os.environ["WHISPER_MODEL"] = "large-v3-turbo"

server = subprocess.Popen(["uvicorn", "app:app", "--host", "0.0.0.0", "--port", "8000"])
tunnel = subprocess.Popen(
    ["./cloudflared", "tunnel", "--url", "http://localhost:8000"],
    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True
)

for line in tunnel.stdout:
    m = re.search(r"https://[a-z0-9-]+\.trycloudflare\.com", line)
    if m:
        print("Paste this URL into SubStudio:", m.group(0))
        break
```

4. Copy the printed `https://*.trycloudflare.com` URL into SubStudio and tap **Test Server**.

---

## Option 3: Local PC / Mac / Linux over Wi-Fi

Best for zero cloud limits and fastest local network upload.

1. Install Python 3.10+ and `ffmpeg`:
   - Windows: `winget install Gyan.FFmpeg`
   - macOS: `brew install ffmpeg`
   - Linux (Ubuntu/Debian): `sudo apt install ffmpeg`
2. Start the server from this folder:
   ```bash
   cd whisper-server
   pip install -r requirements.txt
   uvicorn app:app --host 0.0.0.0 --port 8000
   ```
3. Find your computer's local Wi-Fi IP (`ipconfig` on Windows, `ifconfig` / `ip addr` on macOS/Linux).
4. Enter `http://<YOUR_PC_IP>:8000` in SubStudio (both phone and PC must be on the same Wi-Fi network) and tap **Test Server**.

---

## Choosing a Whisper Model

| Model | Best Hardware | Notes |
| --- | --- | --- |
| `tiny` / `base` | Any CPU | Fastest draft subtitles |
| `small` *(default)* | Free HF CPU / Laptop | Best balance of speed and accuracy |
| `medium` | Colab GPU / Fast CPU | Better punctuation and accents |
| `large-v3-turbo` | Colab T4 GPU / NVIDIA GPU | Highest accuracy and multilingual quality |

## Troubleshooting

- **HTTP 502 / 503 on Hugging Face Spaces**: Free Spaces go to sleep after 48 hours of inactivity. Wait 30–60 seconds and tap **Test Server** again to wake it up.
- **HTTP 401 / 403**: Your `WHISPER_AUTH_TOKEN` does not match the **Access Token** entered in SubStudio.
- **Local IP won't connect**: Ensure `--host 0.0.0.0` is used (not `127.0.0.1`) and allow port `8000` in your OS firewall.
