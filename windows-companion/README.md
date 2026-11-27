# RelayPulse Windows Companion

Desktop receiver for the **RelayPulse** Android app. Every time you launch this Windows app, it automatically:

1. Starts the local WebSocket server (`ws://<YOUR_PC_IP>:8765/ws/mobile`).
2. Broadcasts a LAN UDP wake beacon on port `8766` so RelayPulse on your phone wakes up immediately from reconnect backoff.
3. Sends `{"type": "command", "action": "START_PIPELINE"}` to your phone as soon as it connects, starting the live message pipeline and flushing any queued messages.
4. Displays every forwarded message in real time and appends it to `received_messages.jsonl`.
5. Sends `STOP_PIPELINE` cleanly when you close the Windows app.

## Quick Start on Windows

1. Ensure **Python 3.10+** is installed on Windows.
2. Double-click **`start_relaypulse.bat`** (or run `pip install -r requirements.txt && python relaypulse_windows.py`).
3. Copy the **Mobile Endpoint URL** shown in the top bar (e.g. `ws://192.168.1.100:8765/ws/mobile`) into the RelayPulse Android app, match the Bearer Token if set, and tap **Start Relay**.
4. Allow Python through **Windows Defender Firewall** on your Private Wi-Fi network (TCP `8765` and UDP `8766`).

## Optional: Auto-Start When Windows Boots

Press `Win + R`, type `shell:startup`, press Enter, and place a shortcut to `start_relaypulse.bat` inside that folder. Every time Windows starts, RelayPulse Desktop launches and automatically signals your phone to start the pipeline.
