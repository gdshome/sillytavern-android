# Taproom

An unofficial native Android client for SillyTavern. It uses the server's own HTTP endpoints and has no WebView.

Version 1.1 has a dark violet look with picture cards, and shows the character behind the chat. The card tabs are your own SillyTavern tags and favourites.

## Set up the server

1. In SillyTavern's `config.yaml`, set `listen: true`.
2. Let the phone in. Either add its IP address to `whitelist`, or set `whitelistMode: false` and turn on `basicAuthMode` or `enableUserAccounts` (with a password).
3. Restart SillyTavern. If the computer has a firewall, allow port 8000.
4. In the app, enter `http://<computer's IP>:8000`.

Don't open the port to the internet. Away from home, use a VPN such as Tailscale or WireGuard.

## What it uses from SillyTavern

The selected API, model, preset, prompt order, persona, author's note, lorebooks, and context and instruct templates all come from the server's saved settings. API keys stay on the server. Change these in SillyTavern; the app reads them again each time a chat is opened.

## Not supported

- Group chats (the lists leave them out).
- KoboldAI Classic, NovelAI and Horde. Chat Completion and Text Completion work.
- Extensions, regex scripts, tool calls, vector storage, images in prompts, and logit bias.
- Lorebook sticky and cooldown timers, and minimum activations.
- Token counts are estimated, so a very long chat can be cut at a slightly different message than in SillyTavern.

## Code

- `core/StClient`: session cookie, CSRF token, sign-in, streaming.
- `core/Prompts`, `Macros`, `Lore`: prompt building, ported from SillyTavern 1.20.1's web client.
- `core/Requests`: request settings for each provider.
- `core/Chat`: the chat file, swipes, edits and saving.
- Everything outside `core` is the interface.

Open the folder in Android Studio, or run `build.sh` on Ubuntu 24.04. The signing key isn't in this repository. Put `taproom.jks` in this folder and its password in the environment variable `TAPROOM_KEY_PASSWORD`. Android only installs an update that is signed with the same key.
