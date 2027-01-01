# Release notes

What changes for the people who use the app, newest version first.

## 0.2.1

### New

- **Use the devices that other operators share.** "Other devices", in the chat's menu, now has them apart, each with the name of its owner: "Pixel (Ana)". Tick one and the agent can use in that chat what its owner lets it. Only between operators, and the server needs the version that has this.
- **Hide the folders you have read.** The line under your folders leaves only those with something unread, each with its count, and says how many more there are: tap it again and they come back. A folder returns by itself when something arrives. Each device keeps its own choice.
- **Screenshots, of your phone or of your computer.** The desktop app can now give them too. An agent that may use both sees one tool and chooses the device, as long as both apps are up to date.

## 0.2.0

### New

- **The same folders on all your devices.** Your folders, their names, their order and the sessions in them are now kept by your servers, so what you do here shows on your other devices, and the other way round. Without connection you go on as always, and it is sent when the server is back. Whether a folder is folded, its style and the ephemeral sessions in it stay on each device.
- **Use your other devices from a chat.** The agent now has the tools of the device you write from. To add another, open "Other devices" in the chat's menu and tick it: from your phone it can run something on your Mac, and from your Mac it can find your phone. Each chat keeps its own choice, the same on all your devices, and a line over the box says what else is in use. What each device lets an agent do is still turned on in that device.
- **Give this phone a name.** In Settings. Your other devices show it, and your agents use it to choose between devices. Its model is still the name until you change it.
- **Remove the devices you no longer use.** Each server has "Your devices": the ones that can enter with your account, and when each was last used. Remove one and it loses its access at once; your conversations stay.
- **Removing a server also removes this phone from it.** Before, the server kept it in its list for good. Without connection it stays there, and you can remove it from another device.
- **Pairing again no longer leaves a duplicate.** The server forgets what this phone was before and keeps only the new one. Your other devices are not touched.
- **Two folders cannot share a name.** Create one with a name you already have and the session goes into that folder.

- **Adding a server is clearer.** The registration token has two blocks with the dash already there: upper or lower case is the same, you can paste it whole, and the form says how many characters are missing. An unfinished token is no longer sent. "Address or QR" also takes the text of the QR, which fills in the address, the port and the token.

### Fixed

- **A new session no longer vanishes as soon as it is created.** It could leave the list, and close its chat, if the sessions were being refreshed at that moment.

### Changed

- **Your folders start from scratch.** The ones you had on this phone are gone after updating. Their sessions are not touched: they go back to the list.
- **In a chat, the agent no longer has the tools of all your devices at once.** Only those of the one you write from and the ones you tick. Telegram goes on as before.

The server needs to be updated too. Until it is, your folders stay on this phone, and they are sent once it can keep them. The tools of this phone do not work until then either.

## 0.1.29

### New

- **Go back or forward 5 seconds.** The audio player has two new buttons, so you can hear a sentence again without finding the spot yourself. In the side tab, they appear when it unfolds.
- **The same in the notification.** It now shows back 5 seconds, play or pause, and forward 5 seconds. With cascade playback on, previous and next are still there when you expand it.

## 0.1.28

### New

- **See how far each message got.** Your messages carry a small mark in the corner: a clock while they are still on the phone, one check once the server has them, two checks once the agent has read them.
- **Edit a message before the agent reads it.** With a message at one check, swipe it left or hold it and choose "Edit". It leaves the queue, and the ones you sent after it wait until you finish. Save sends the new text, then the rest in order. Cancel, or leave the chat, and the original goes. If the agent read it first, the app tells you and nothing changes. Voice notes cannot be edited, but they do wait their turn.

### Fixed

- **"I'll fold it into what I'm doing" no longer stays under your messages.** The checks say it now, and they change when the agent reads the message.

Two checks and editing need the server updated too. With an older one, your messages stay at one check.

## 0.1.27

### Fixed

- **The buttons of a confirmation are always whole.** When what the agent asked for took many lines, "Reject" and "Allow" ended up under the edge of the screen. Now the text scrolls and the buttons stay in place.

## 0.1.26

### New

- **Your agent can answer SMS for you.** Turn on `listen_sms` on the agent's screen and ask it to watch someone's messages. You confirm who, for how long and what for: 24 hours unless you say otherwise, 21 days at most. Each number gets a session of its own, where the SMS arrive and the agent answers. SMS from anyone else are neither read nor kept. To answer with the app closed, turn background mode on.
- **Reply without asking.** A switch under `listen_sms` lets that agent answer the numbers it listens to without your confirmation. It starts off, and every other SMS still asks.
- **See what is being listened to.** Sessions that listen to SMS wear a small message icon, and the agent's screen lists each number with the time left and a button to stop.
- **Renew a subscription.** Hold the session, or open its menu, and choose "Renew subscription" to start its time again, also after it ended.

### Changed

- **At most 3 SMS per message.** An agent that writes a longer text is told how much fits and has to shorten it. Nothing is sent until it does, and the app never changes the text.

## 0.1.25

### New

- **Your agent can take photos.** Turn on `take_photo` on the agent's screen. It uses the rear camera unless you ask for the front one, and with background mode on it also works with the app closed or the phone locked.
- **Your agent can take screenshots.** Turn on `take_screenshot` on the agent's screen, then turn on "Inaki screenshots" in the phone's accessibility settings. Needs Android 11 or later.
- **You confirm each photo and screenshot** before it is taken. A switch under each tool lets that agent do it without asking.
- **The tools journal is one tap away.** "Journal" at the top of Servers opens what your agents asked this phone to do.

### Fixed

- **A failed tool call stays red.** When the agent finished, every call of the turn turned green, also the ones that had failed.
- **Look at a tool call without being thrown out.** When the agent finishes, the detail you have open stays open, the calls you unfolded stay unfolded and the conversation stays where you were reading.

## 0.1.24

### New

- **Folders for your sessions.** Hold a session and choose "Move to folder" to file it, ephemeral ones too. A folder folds with a tap and always shows how many unread messages it holds; under a server's or an agent's tab it shows and counts only what belongs there. Hold a folder to rename it, move it up or delete it: its sessions stay. Folders live only on this device. In Settings, "Folder style" chooses between card, header and thread.

### Changed

- **Holding a session opens a menu** to move it to a folder, mark it as read or unread, or rename it. Until now it went straight to renaming.
- **Ephemeral sessions wear an eye mask** instead of a lock.

## 0.1.23

### New

- **Move the side player.** Hold the side tab of the audio player and drag it to the height you want. It stays where you leave it, and a tap still pauses.

### Changed

- **New session in two taps.** The new session sheet opens whole, and a tap on an agent starts the conversation: no more swiping up to reach the button. Agents follow the way you group your sessions, and with many of them they show as a grid. The sheet turns dark when you choose an ephemeral session, and opens that way from the Ephemeral tab.
- **Sharing to Inaki, redesigned.** Your agents are now at the top: tap one and send, without going past all your sessions. Below are your latest conversations, with a search for the rest, and the inboxes under their agent's name. What you share shows as a link or with its thumbnail, and the bar at the bottom always says where it is going.
- **Back is predictable.** Back from a conversation always goes to the session list, however you got there, and Back again leaves the app. It no longer goes through the conversations you opened before.
- **Smoother way out of a conversation.** Going back slides the conversation to the right while it fades.

### Fixed

- Starting a session from an agent's tab now offers that agent first, instead of the first one of its server.
- Tapping the background mode notification no longer opens another copy of the app on top of the one already open.
