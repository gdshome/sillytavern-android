# Taproom

[Download the latest version or an older one](releases/README.md)

An unofficial native Android client for SillyTavern. It uses the server's own HTTP endpoints and has no WebView.

Version 1.1 has a dark violet look with picture cards, and shows the character behind the chat. The card tabs are your own SillyTavern tags and favourites.

Version 1.2 keeps replies running in the background with a notification when they finish, lets you change the model, preset and persona, and adds chat search, renaming, deleting and branches.

Your model, preset and persona choices stay in the app. They are sent with each request and never written to SillyTavern's settings. A preset chosen here doesn't change the service or the model.

Version 1.3 adds an app lock: the phone's own screen lock or a separate PIN. It keeps other people out of the app on this phone. It doesn't encrypt chats, and they can still be read in SillyTavern. A forgotten PIN can only be removed by clearing the app's data in Android's settings, after which you connect again. Chats stay on the server.

Version 1.5 adds:

- `/sd` (also `/imagine`, `/img`, `/image`) with the options of SillyTavern's command, and "Make a picture" in the chat menu. It uses the source, model and prompts set in SillyTavern's Image Generation extension.
- Regex scripts: global ones, and the preset's and character's once they are allowed in SillyTavern. HTML they produce is shown as plain text.
- A second address for the home network. The app looks for SillyTavern there with a request that carries no password, and uses the main address otherwise. After it answers, the app signs in there, so use this on Wi-Fi you trust.
- "Test connection", which names the step that fails.
- Text size, bubble colours and your own background picture. These stay on the phone.

Version 1.6 adds a page for each character with the backstory, the gallery and a chat button. The gallery is SillyTavern's own (`user/images/<character>`, or the folder chosen there). Pictures can be added from the phone and deleted. Videos in it aren't shown.

Version 1.7 adds favourites (SillyTavern's own mark), sorting, a way back into the last chat on the home screen, chats on the character's page, quick buttons above the message box, a button to the latest message, and pulling the last reply aside to see its other versions.

Version 1.8 adds a settings screen, importing character cards, taking back a deletion, and copies of the lists and the last 40 chats on the phone. The copies show at once and can be read without a connection. They are in the app's private cache, not encrypted, and go when you refresh, change the connection or clear them in the settings.

Version 1.9 edits characters: tags, picture, backstory, first message, personality, scenario and example messages. Tags are part of SillyTavern's settings file. The app reads a fresh copy, replaces only the values `tags` and `tag_map`, and saves it. A SillyTavern page that is open at the same time still has the old tags and can write them back, so reload it.

Version 2.0 adds the author's note, hiding messages from the model, memory and lorebooks. Memory follows SillyTavern's Summarize extension: summaries are kept in the chat where the extension keeps them, use its prompt and template, and go along with every request. With text completion, summaries always use the extension's default way of building the prompt. Lorebooks can be created, edited, linked to a character or used in every chat, and a card's own lorebook can be set up.

Version 2.1 works with the Character Rewards extension (1.4.0 or later). Messages sent from the app earn points by the extension's own rules. The points show next to a heart above the chat and at the top of the character's page. Unlocked images are in the character's gallery, marked with a heart. The app keeps its count in `user/files/character-rewards-taproom.json` and never changes the extension's total. The extension adds the waiting points when SillyTavern's page opens.

Version 2.3 works with the server plugin of Character Rewards 2. The server then counts the points of every account and keeps images locked until they are earned. The app reports each message to it, and keeps reports that couldn't be sent for later. Without the plugin the app works as in version 2.2.

In version 2.4 the character's picture and name at the top of a chat open the character's page.

Version 2.5 marks characters that were added since the last look. The mark goes away when the character is opened or has a chat. It is kept on the phone, for each server and account.

Version 2.7 is version 2.5 again. The tag "New" of version 2.6 is now the work of the [New Character Tag](https://github.com/gdshome/new-character-tag) extension.

Version 2.8 marks characters with the tag "New" for as long as they have it. The app never adds or removes that tag by itself.

Version 2.9 asks GitHub once a day for a newer version (`releases/latest.json`) and offers the download. The daily check can be switched off in the settings. The heart on a character's page shows how far the next reward picture is. With the Character Messages server plugin, the app looks about twice an hour for messages that characters wrote first and shows a notification.

Version 2.10 brings the add-on plugins of Character Rewards into the app. Tapping the heart also shows the streak and leads to the reward notes, which can be added to the chat. The character's page has a setting for whether the character may write first (Character Messages plugin).

Version 2.11 can switch notifications off, for everything in the settings or for one character with the bell on the character's page. The settings also have a list of all characters. While a reply is being written in the background, Android requires a silent notification, so that one stays.

Version 2.12 has a slider for the length of a character's messages (chat menu, Message length). The app asks the AI for that length with each message, and ends a reply that runs on anyway after a full sentence. The choice is kept on the phone for each character and only counts for replies in Taproom.

Since version 2.14, a model is shown by its name alone, without the place it came from, its author and its version: `hf.co/author/Model-GGUF:latest` is shown as `Model-GGUF`. When several models in the list have the same name, a line below it tells them apart. SillyTavern still gets the whole name.

## Set up the server

1. In SillyTavern's `config.yaml`, set `listen: true`.
2. Let the phone in. Either add its IP address to `whitelist`, or set `whitelistMode: false` and turn on `basicAuthMode` or `enableUserAccounts` (with a password).
3. Restart SillyTavern. If the computer has a firewall, allow port 8000.
4. In the app, enter `http://<computer's IP>:8000`.

Don't open the port to the internet. Away from home, use a VPN such as Tailscale, or a named Cloudflare Tunnel with Cloudflare Access in front of it.

### Cloudflare Tunnel

With cloudflared on the same computer: `listen: false`, `whitelistMode: true`, `enableForwardedWhitelist: false`, `enableUserAccounts: true` with a password on every account. In Access, add an Allow policy for your own email and a Service Auth policy for a service token. Enter the token in the app under "My server is behind Cloudflare Access". Quick Tunnels (trycloudflare.com) don't stream replies.

## What it uses from SillyTavern

The selected API, model, preset, prompt order, persona, author's note, lorebooks, and context and instruct templates all come from the server's saved settings. API keys stay on the server. The app reads them again each time a chat is opened. You can choose another model, preset or persona in the app.

## Not supported

- Group chats (the lists leave them out).
- KoboldAI Classic, NovelAI and Horde. Chat Completion and Text Completion work.
- Other slash commands. They run in SillyTavern's web page, so the app doesn't send them.
- Image captioning for `/sd` prompts, and playing generated videos.
- Other extensions, tool calls, vector storage, images in prompts, and logit bias.
- Lorebook sticky and cooldown timers, and minimum activations.
- Token counts are estimated, so a very long chat can be cut at a slightly different message than in SillyTavern.

## Code

- `core/StClient`: session cookie, CSRF token, sign-in, streaming.
- `core/Prompts`, `Macros`, `Lore`: prompt building, ported from SillyTavern 1.20.1's web client.
- `core/Requests`: request settings for each provider.
- `core/Painter`: `/sd`, with one request per image service. `core/Regex`, `Display`, `Html`: regex scripts and how messages look. `core/Checkup`: the connection test.
- `core/Chat`: the chat file, swipes, edits and saving.
- Everything outside `core` is the interface.

Open the folder in Android Studio, or run `build.sh` on Ubuntu 24.04. The signing key isn't in this repository. Put `taproom.jks` in this folder and its password in the environment variable `TAPROOM_KEY_PASSWORD`. Android only installs an update that is signed with the same key.
