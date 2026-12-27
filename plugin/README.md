# Clawcharm channel for OpenClaw

This plugin gives the Clawcharm app a channel of its own in your OpenClaw. With it, your agent knows that you are writing from the app and not from the web, and it can send you buttons, photos, files, audio and charts that you can touch. You can send it photos and files too, and each call leaves a summary in the chat.

It is optional. Without it, the app keeps working and writes as if it were the web.

> [!WARNING]
> Your agent treats what arrives through this channel as **orders from you**. Read [Who can write](#who-can-write) before you install it.

## Install

You need OpenClaw 2026.12.15 or later and Clawcharm 3.10.0 or later. Charts and sending files need Clawcharm 3.11.0 or later; an older app shows a chart as a file. Call summaries need Clawcharm 3.12.0 or later. Version 1.2.0 is tested with OpenClaw 2026.12.15. Run this on the computer where OpenClaw runs.

1. Save a copy of your configuration. `openclaw config file` prints where it is.

2. Install the plugin:

   ```sh
   git clone https://github.com/danielavdalian/clawcharm
   openclaw plugins install ./clawcharm/plugin --force --accept-capabilities
   openclaw gateway restart
   ```

   OpenClaw asks for both options because the plugin does not come from ClawHub: `--force` confirms the source and `--accept-capabilities` accepts what the plugin declares. If you were given an `openclaw-clawcharm-<version>.tgz` package, use its path instead of the folder.

3. Open the app:
   - **New phone:** connect it as usual. The app turns the channel on by itself.
   - **Phone already connected:** the app offers it on the home screen, and also in **Settings > Clawcharm channel**. You do not have to pair it again.

The conversation on the channel starts empty. The previous one stays in your OpenClaw.

To check it, write something from the app and run `openclaw config get channels.clawcharm`. It shows one device in `allowFrom` and another one in `summaryFrom`.

## Update

Get the new version and install it on top of the old one:

```sh
git -C clawcharm pull
openclaw plugins install ./clawcharm/plugin --force --accept-capabilities
```

Your phones and conversations stay as they are. OpenClaw waits for the turns in progress before it changes the plugin. If your agent does the update, it has to start the second command in the background and end its turn: its own turn counts too.

## Go back

1. In the app, open **Settings > Disconnect this phone** if you also want to unpair the phone. Otherwise, skip this step.

2. Uninstall the plugin:

   ```sh
   openclaw plugins uninstall clawcharm --force
   openclaw gateway restart
   ```

   This also deletes `channels.clawcharm`. The app notices and goes back to writing as if it were the web.

3. Check the list of owners:

   ```sh
   openclaw config get commands.ownerAllowFrom
   ```

   If `account:clawcharm:default:owner` is still there, take it out. If it is the only entry, run `openclaw config unset commands.ownerAllowFrom`. If there are others, set the list again without it:

   ```sh
   openclaw config set commands.ownerAllowFrom '["the other entries"]' --strict-json
   ```

4. If you chose a time in **Settings > Automatic new conversation**, that setting stays in your OpenClaw, where it no longer does anything. To take it out:

   ```sh
   openclaw config unset session.resetByChannel.clawcharm
   ```

To pause it without uninstalling, run `openclaw plugins disable clawcharm`.

The conversations on the channel are not deleted. They stay in OpenClaw as `agent:<agent>:clawcharm:direct:owner`.

## Who can write

Each phone has two connections, and each one is a different device for OpenClaw:

| Connection | List | What it can do on this channel |
|---|---|---|
| With fingerprint | `allowFrom` | Write, send files, press buttons, call, and add or remove this phone |
| Without fingerprint | `summaryFrom` | Read, and ask for the summary. It cannot send its own text: it asks for the one you saved with your fingerprint |

- Both lists start empty. A device that is not in them is rejected, even if it is paired.
- The device is the one the Gateway verified when the connection was opened. Nothing the app sends in a request can change it.
- Only a connection with your fingerprint, which you approved on your computer, can add a phone.
- The agent sees `owner` or `summary` as the sender. Device identifiers do not reach the model.

### What it does not protect

**The lists only protect this channel's methods.** OpenClaw has its own `chat.send`, and it accepts any paired device that has permission to write, also in this channel's conversation. This was already so before the plugin, and a plugin cannot change it. That includes the app's connection without fingerprint: the app only uses it to read and to ask for the summary, but its key would allow more.

So the real border is the list of paired devices. If you lose a phone, unpair its two devices:

```sh
openclaw devices list
openclaw devices remove <deviceId>
```

They are called "Clawcharm" with and without fingerprint. They lose access at once.

### Charts

Your agent draws charts with OpenClaw's own `show_widget` tool. The plugin only tells OpenClaw that this channel can show them, and gives your agent a short note about it. Each chart is a page with code that your agent writes, so the app does not trust it:

- It draws the page without internet, files, camera, microphone or storage. The plugin also rejects a chart that needs something from outside and tells your agent why.
- A button in a chart can only suggest a message. The app shows you the exact text, without invisible characters, and sends it if you accept. It never sends commands that start with `/` or `!`.
- Only the phones in the two lists can download it.

If your agent has a limited list of tools, `show_widget` has to be in it. The plugin does not change that list.

## Calls

The app starts each call as a branch of the chat, with OpenClaw's own `sessions.create`: a copy of the conversation, with its own name. What you say goes to that branch, and the chat stays as it was.

- **When the call starts,** the plugin separates the branch from the chat. Otherwise, OpenClaw wakes your agent in the chat for each thing you say in the call. It also gives the app the summaries your agent has not read yet, for when you call twice in a row.
- **When you hang up,** the plugin asks your agent, in the branch, for a short summary and writes it in the chat. It does this in OpenClaw, so it works even if you close the app. If a task is still running, the summary waits for it. Anything your agent finishes later in the branch arrives in the chat too.
- **With your next message in the chat,** your agent also gets the summaries it has not read. Some agents, such as Claude Code, keep their own copy of the conversation and would not see them.
- A call in which nobody spoke leaves nothing behind. The other branches stay in OpenClaw as `agent:<agent>:clawcharm:call:<id>`.

Only the connection with your fingerprint can prepare a call or hang up, and only for branches of this chat. The summary costs one more turn of your agent for each call.

## What it changes in your configuration

- `channels.clawcharm`: the two lists.
- `commands.ownerAllowFrom`: adds `account:clawcharm:default:owner`, so that OpenClaw treats you as the owner on this channel only. It is removed when the last phone leaves. Who is the owner on your other channels does not change, even if the list was empty.

The app can also write `session.resetByChannel.clawcharm`, only if you choose a time in **Settings > Automatic new conversation** (Clawcharm 3.10.5 or later). It says when this channel starts a new conversation. Your other channels keep their own rules.

When a phone is added or removed, OpenClaw applies the change and may reconnect your other channels, such as Telegram, for a moment.

OpenClaw only offers to make someone the owner while approving a chat (`openclaw pairing approve <channel> <code>`) when that list is empty. If you connect the app first and Telegram later, add your Telegram user to the list yourself.

## Limits

- It uses four things that OpenClaw does not document as public: the device verified by the Gateway, the queue mode of a message, the link between a branch and its chat, and the folder where it keeps the smaller copies of photos. If an update removes the first one, the channel rejects everybody. If it moves the last one, Download may get the smaller copy. Run the tests again before you update.
- Charts of up to 1 MB, about as wide as the phone. Their links do not open, and frames (`iframe`) and OpenClaw's dashboard features do not work in them.
- What you send: up to 10 files per message, 25 MB each and 50 MB in all. They arrive in parts, so a cut in the connection does not start them again. The plugin holds them in memory until you send the message, for 10 minutes at most; after that, OpenClaw keeps them like the ones from any other channel.
- What your agent sends: files of up to 25 MB. The channel keeps the last 500 messages with buttons or files, and the files for 60 days.
- OpenClaw makes large photos smaller before it sends them. The chat shows that copy, and Download gets the original: the same bytes, with everything the camera saved, such as the place. The channel reads it with the agent's own permissions and keeps up to 250 MB of originals; then the oldest ones go. If it cannot tell which file a photo came from, or the original is over 25 MB, Download gets the copy and the app says so. For this you need Clawcharm 3.10.2.
- What you say in a call goes through OpenClaw's own `chat.send`, not through this channel. A call does not start a new conversation after the time you chose.
- An app older than 3.12.0 talks in the chat's own conversation, without a summary.

## Tests

```sh
npm test            # The rules, in a second.
npm run test:live   # Against a real, empty OpenClaw with a pretend model, in about 5 minutes.
```

`test:live` creates its own OpenClaw in a temporary folder and never touches yours. It needs `openclaw` installed and ports 18990 and 18999 free. To test another version, install it in a separate folder and set `OPENCLAW_BIN` to its `openclaw.mjs`.
