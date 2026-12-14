# My Assistant — Server mode (all keys on Render, none on the phone)
**New:** Settings > Server (keys): switch on, enter your Render URL and APP_TOKEN. Then Gemini (25+ keys), Groq, OpenRouter, Claude and ElevenLabs all go through your server and the phone holds no key.
When one key hits its limit the server uses the next key and repeats the same request, so the conversation continues without loss. See `proxy/README.md`.
**Many people:** each person gets a personal token with their own daily limit (see `proxy/README.md`, section "Many people"). The server address is already filled in the app.
This change was written without an Android SDK and has not been compiled; if Android Studio shows a red error, send me the exact text.

# My Assistant — Phase 7A (colourful assistant screen) on top of Phase 6

Build steps are the same as before (below). **New this phase: Gradle downloads the Porcupine wake word library
(`ai.picovoice:porcupine-android:3.0.2`) from Maven Central, so the first sync needs internet. This phase was written
without an Android SDK at hand, so it has not been compiled yet. If Android Studio shows a red error, send me the exact text.**

## What is new in Phase 7A (v0.8)
- **Colourful assistant screen**: when the assistant is active (wake word, widget, notification "Bolo", mic button) a glow and a small card appear.
  - Listening: rainbow glow rises from the bottom and follows your live voice; the card shows your words.
  - Thinking: spinning multi-colour ring with sparkles; the card shows the tool running ("Contact dhoondh raha hoon…").
  - Speaking: flowing waveform that follows the audio (cloned voice: real loudness; phone voice: gentle motion); the reply is a subtitle that fades out.
  - Confirming: the card becomes the question with big Haan (green), Nahi (red) and STOP; a spoken answer still works, and tapping a button now stops the question being read at once. An unclear spoken answer is retried twice.
  - Error / STOP: short red-orange flash.
- **Where it shows**: over any app through the Accessibility overlay; if Accessibility is off, through "Display over other apps"; if both are missing, inside our own app. While our app is in front, the in-app copy is used.
  Only the card takes touches; the glow never blocks the app below. The card stays clear of the navigation bar and cutouts and follows rotation.
- **Settings > Look**: style (Bottom glow / Edge glow / Orb), intensity, animation on/off (off = reduced motion), "show my words", theme (Auto/Light/Dark), and a Preview button (each state 2 seconds). The card shows the Assistant name from Settings.
- Android 13+ draws the glow with an AGSL shader; Android 8-12 (or any phone where the shader fails) uses layered gradients. No allocations in the draw loop; animation pauses with the screen off.
- Wake word: the glow goes up before the app opens (Android 15 only allows opening the screen from the background while an overlay window is visible). If Android still refuses, the glow disappears after 5 seconds; use the "Bolo" notification button.
- Dark-mode window background (no white flash on start). The old plain banner is gone; every existing flow (calls, messages, Play Store installs, screen control) uses the new look through the same showOverlay/hideOverlay calls.

### Phase 7A tests
1. Settings > Look > Preview: Sunna, Sochna, Bolna, Haan/Nahi and Error each show for 2 seconds.
2. Say "Rahul ko call karo": glow follows your voice, card shows partial words, then the Haan/Nahi card. Tap Nahi: nothing is dialled.
3. Open YouTube, then say the wake word: glow appears over YouTube first; the app opens.
4. Accessibility on, "WhatsApp par X ko message bhejo": status line and STOP pill are visible over WhatsApp; STOP works.
5. Turn Accessibility and "Display over other apps" off: the same visuals appear inside our app only.
6. Try Edge glow, Orb, Light and Dark theme, animation off, "show my words" off; rotate the phone.

### Phase 7A limits and troubleshooting
- Android 13+ shader path and the Android 15 wake-launch rule could not be run on a device when this version was written: if the glow looks wrong, turn the Style to Orb or report the phone model.
- The glow is decorative and ignores cutouts (it may run under a notch); the card respects them.
- Phone voice (Android TTS) gives no audio level, so the speaking waveform moves by itself. Wake word listening is paused during a command, so its microphone level is not used.
- Some brands (Xiaomi, Oppo, Vivo) hide overlay windows when "Display over other apps" or Autostart is off: see the setup wizard.
- Not in 7A: conversation countdown ring, barge-in, and steps 7B-7D features.

## What is new in Phase 6
- **Wake word (Settings > Wake word):** turn it on, paste a free Picovoice AccessKey (console.picovoice.ai), press Save.
  A notification "Jarvis tayyar hai" appears and stays. Say "Jarvis": a beep, the app opens and listens.
  - Built-in word is **"Jarvis"**. For your own assistant name, make a keyword on the Picovoice console (platform: Android),
    download the `.ppn` file and pick it with the ".ppn file chuno" button. Porcupine language support is limited; check on the console that your word can be trained.
  - The microphone is handed back to the app whenever the app is on screen or a command is running, and taken again afterwards.
  - **Ignored while the phone is locked** (on purpose: nobody should be able to give commands to a locked phone).
  - Needs "Display over other apps" (wizard) so Android lets the service open the app from the background.
  - After a **restart** Android 14+ does not let a microphone service start by itself. You get a notification: tap it once.
  - Picovoice checks the key online when it starts, so the first start needs internet.
- **Quick actions (no wake word needed):** home-screen widget "Bolo" (long-press home > Widgets > My Assistant), and the
  "Bolo" button in the listening notification. Both open the app and start listening. The mic button and the typed box are unchanged.
- **Action log (Home > Logs, or Settings):** what was heard, what was done, what was spoken, with time. Delete one entry or everything.
  Newest 500 are kept. It lives only on the phone.
- **Background reliability:** wizard steps for Display over other apps and Battery optimization, plus a guide for your phone brand
  (Xiaomi/Redmi/Poco, Oppo/Realme/OnePlus, Vivo/iQOO, Samsung, others) with a button that tries to open the Autostart screen.
- **Optional proxy (proxy/ folder):** a tiny Node.js server for Render that holds the Anthropic key. In Settings > Claude proxy,
  switch it on, enter the URL and token. Claude requests then go through it; the Claude key on the phone can stay empty.
  Only Claude uses it. Gemini, Groq, OpenRouter and ElevenLabs still use keys stored (encrypted) on the phone. See proxy/README.md.
- Volume-down long press, the STOP button in notification and overlay already existed (Phase 3).

## Phase 6 tests
| Do | Expected |
|---|---|
| Settings > Wake word on, paste key, Save, allow Mic | Notification "Jarvis tayyar hai": "Sun raha hoon" |
| Press Home, say "Jarvis" | Beep, app opens, "Sun raha hoon…", then your command runs |
| Say "Jarvis" while the app is open | Nothing (the app already owns the mic; use the mic button) |
| Lock the phone, say "Jarvis" | Nothing happens |
| Notification button "Bolo" / widget | App opens and listens |
| Notification "Band karo" | Listening stops, Wake word switch is off in Settings |
| Home > Logs after a few commands | Entries with Suna / Kiya / Bola; Delete works |
| Proxy on, Claude key empty, say a command that needs AI | Works; Render log shows the request |
| Proxy token wrong | Reply says "API error 401: Bad or missing token" |
| Restart phone (wake word on) | Notification "Wake word band hai"; tap it, listening returns |

## Phase 6 troubleshooting
- Gradle cannot find `porcupine-android:3.0.2`: check internet; if Picovoice has a newer version, change the number in `app/build.gradle.kts`
  (keep `ai.picovoice:porcupine-android`). Keyword files (.ppn) must be made for the same Porcupine version line; if the notification says
  "Wake word shuru nahi hua", re-create the .ppn on the console and make sure its platform is Android.
- Notification says "Picovoice key daalo" or an activation error: the AccessKey is wrong, or no internet at start.
- "Jarvis" heard but the app does not open: allow Display over other apps; some brands (Xiaomi) also need "Display pop-up windows while running in the background" under App info > Other permissions.
- Wake word stops after a while: battery optimization / autostart (wizard guide for your brand), lock the app in Recent apps.
- Too many false triggers: lower Sensitivity. Does not trigger: raise it, or train a longer keyword (two or three syllables work best).
- Proxy first call is slow: Render's free plan sleeps; the first request after a pause can take up to a minute. Retry once.


## Build (first time ~15-30 min, mostly downloads)
1. Install Android Studio (developer.android.com/studio).
2. Unzip, then File > Open > select the `MyAssistant` folder. Let Gradle sync; accept SDK 35 if asked.
   If Studio offers to upgrade the Android Gradle Plugin, choose "Remind me later".
3. Phone: Settings > About phone > tap "Build number" 7 times, then enable Developer options > USB debugging.
4. Connect by USB and press Run, or Build > Build APK(s) and copy
   `app/build/outputs/apk/debug/app-debug.apk` to the phone and install it.

Command line alternative (needs the Android SDK): `./gradlew assembleDebug`

## What is new in Phase 5
- **Memory:** "yaad rakho ki meri favourite singer Arijit hai" saves a note. Notes (newest 25) go to the AI with every command as data,
  so it knows your preferences. Saved in a private database on the phone. Skills > Yaaddasht lists and deletes them.
- **Macros:** say "jab main good morning bolun to time batao, reminders padho aur YouTube kholo". The app reads the plan back and saves it
  only after your "haan". Later, saying exactly that phrase runs the plan through the AI, with the usual confirmations for calls and messages.
  Or add one by hand in Skills > Macros. Hindi and English phrases are separate macros.
- **Alarm and timer** through the Clock app: "subah 6 baje ka alarm lagao", "weekdays 7:30 alarm", "10 minute ka timer".
- **Reminders** (own notification, survive restart): "kal shaam 5 baje yaad dilana ki ...", "20 minute baad reminder".
  Allow Notifications and "Alarms and reminders" in the wizard, or they can be late or silent. The notification is not spoken aloud yet.
- **Calendar:** "Monday 3 baje dentist ka event jodo" adds to your main calendar with a 10-minute alert. "Is hafte kya schedule hai?" reads it.
  Without calendar permission it opens Calendar's own form instead and says it is NOT saved yet.
- **Notifications:** "WhatsApp pe kya aaya?" reads recent ones. Banking, payment and authenticator apps are never kept. OTPs are hidden.
  Kept in memory only, so after the app is restarted the list starts empty. Needs Notification access in the wizard.
- **Phone toggles:** flashlight, volume, brightness, Do Not Disturb, Wi-Fi, Bluetooth, and music play / pause / next.
  Android decides what an app may do: **Wi-Fi on Android 10+ and Bluetooth on Android 13+ cannot be switched by any normal app.**
  The assistant opens the right panel, says you must tap it, and does not claim it is done.
  Brightness needs "Modify system settings", DND needs "Do Not Disturb access" (both in the wizard).
- **Play Store install:** "WhatsApp Business install karo". It opens the Play Store search, reads the screen, picks the result, and when it is
  about to tap Install it asks you (the question names the app you asked for; compare it with the screen). It then waits until the app shows up.
  Rules enforced by the app: Play Store can be controlled only during an install command; a button showing a price is never tapped;
  sign-in, payment or fingerprint screens are never handled, the assistant stops and tells you. Screen control must be enabled.
- **Skills screen** (Home > Skills): a switch per skill. Off means the AI cannot see it and the app refuses it.
- Quick commands with no AI key: "torch on karo", "flashlight off", "pause", "next song", "gaana pause karo".
- Deleting anything by voice (a note, a macro, a reminder) asks you first.

## Phase 5 tests
| Say | Expected |
|---|---|
| "Yaad rakho ki mera favourite singer Arijit Singh hai" | Says saved. Skills > Yaaddasht shows it |
| "Mera favourite singer kaun hai?" | Answers from the note |
| "Jab main good morning bolun to time batao aur YouTube kholo" | Reads the plan, saves after "haan" |
| "good morning" | Runs the plan |
| "5 minute ka timer lagao" | Clock timer starts |
| "Kal subah 6:30 ka alarm lagao" | Alarm appears in the Clock app |
| "2 minute baad reminder do ki chai bana lo" | Notification after 2 minutes, also with the screen off |
| Add a reminder, restart the phone | Reminder still fires (or "Missed: ..." if it was due while off) |
| "Kal 3 baje dentist ka event jodo" | Event in Google Calendar with an alert |
| "Aaj ka calendar batao" | Reads today's events |
| Notification access on, get a WhatsApp message, "abhi kya notification aaya?" | Reads it. A bank SMS or UPI app is never read |
| "Torch on karo", "volume 50 percent karo", "brightness kam karo" | Done (brightness after allowing Modify system settings) |
| "Wi-Fi band karo" on Android 10+ | Opens the Internet panel and says you must tap it |
| "DND on karo" | Asks for DND access the first time, then switches |
| "Gaana pause karo" while music plays | Pauses |
| "Instagram install karo" (if not installed) | Opens Play Store, asks "Install dabaun? Aapne maanga: Instagram", installs after "haan", says installed only when found |
| Install a paid app | Refused, tells you it is paid |
| Switch the "Calendar" skill off, "calendar batao" | Says it is switched off |

## Phase 5 troubleshooting
- Reminder late or missing: allow "Alarms and reminders" and Notifications; on Xiaomi/Oppo/Vivo/Realme turn on Autostart and set battery to No restrictions.
- Notification access cannot be switched on (greyed out): Android 13+ restricted setting. App info > three dots > Allow restricted settings, then retry.
- "Alarm set" but nothing in Clock: some Clock apps ignore silent alarms. Open the Clock app once, or use reminders instead.
- Calendar event goes to the wrong account: the app picks the primary writable visible calendar. Hide other calendars in the Calendar app.
- Play Store install stops at "sign in", "update" or "verify payment": do it yourself, then repeat the command.
- Play Store text is in another language: the assistant reads whatever is on screen, but the Install-button check works best in English or Hindi.
- Macro does not run: the phrase must match exactly what speech recognition writes. Check the last command on Home and make a macro with that wording.
- Database note: memory uses plain SQLite instead of Room, so there is one less build plugin that can fail.

## What is new in Phase 4
- **Voice Studio** (Home > "Voice", or Settings > Voice Studio): tick the consent box, read 14 guided lines (Hindi, English, Hinglish)
  with a live level meter, a clipping warning and a per-clip noise/volume check, then upload. Total needed: 60 s minimum, 120-180 s best.
  "Kamre ka shor check karo" measures the room for 2 quiet seconds first.
- **Cloned-voice replies:** every spoken reply and every confirmation question is spoken through ElevenLabs in your voice,
  streamed so it starts quickly. Behind the `VoiceProvider` interface, so another service can be added later.
- **Cache:** replies up to 300 characters are kept on disk (max 40 MB, oldest removed first). A repeated phrase plays at once,
  with no network and no quota. The cache key includes voice, model and sliders, so changing them never plays old audio.
- **Fallback:** if ElevenLabs fails (no net, wrong key, quota, slow), that reply is spoken by the phone's own voice, and the cloned
  voice is skipped for 45 seconds so a dead network does not slow every reply. Home shows a red note when this happens.
  Replies over 800 characters always use the phone voice, to save quota.
- **Delete everything:** one button deletes recordings, cache and the voice at ElevenLabs, and resets the consent. If ElevenLabs
  cannot be reached, local data is still deleted, the voice id is kept and the button can be pressed again.
- The AI is now told to write Hindi in Devanagari, because the voice reads Roman-letter Hindi with an English accent.

## Set up the cloned voice
1. Make an ElevenLabs account and an API key (elevenlabs.io > Profile > API keys). Instant Voice Cloning normally needs a paid plan;
   check their pricing page. On a free plan the upload fails and the app shows ElevenLabs' own error message.
2. App > Voice > paste the key > tick consent > press "Kamre ka shor check karo" > record all lines in a quiet room, phone 15-20 cm away.
3. Fix any red warning (too loud, too quiet, noisy) by re-recording that line. "Suno" plays a clip back.
4. Press "Upload karke meri awaaz banao". It takes up to a minute or two. Then "Sunke dekho".
5. Speak a command on Home. The reply should come in your voice. Turn the switch off any time to use the phone voice.
- If you edit Settings, press Save before opening Voice Studio; unsaved Settings edits are dropped when you leave that screen.

## Phase 4 tests
| Do | Expected |
|---|---|
| Open Voice Studio, press Record without ticking consent | Message asks for consent, nothing records |
| Record a line while speaking very loudly | Red "BAHUT TEZ" while recording, warning after saving |
| Record with a fan or TV on | "Background shor hai" warning on that line |
| Upload with less than 60 s | Refused, tells how many seconds are missing |
| Upload with a wrong key | Shows ElevenLabs error (HTTP 401) |
| After the clone exists: "Sunke dekho" | Plays your cloned voice; on failure shows the error instead of the phone voice |
| Command on Home: "YouTube kholo" | Reply in your voice |
| Same command again | Reply starts almost at once (cache), even with Wi-Fi off |
| Wi-Fi and mobile data off, new command | Phone voice speaks, red note on Home |
| Press STOP while it speaks | Voice stops at once |
| Delete button | Samples gone, cache 0 MB, voice id gone, consent unticked |

## What was new in Phase 3.5
- **Free AI providers with failover:** Gemini, Groq, OpenRouter and Claude. Order, key, model name and on/off for each are in
  Settings. If one hits a limit or fails, the next one is used. It never switches after a call, message or tap was already done.
- **Fast commands without AI** (no key, no limit): "X kholo", "open X", "X ko call karo", "call X", "call kaat do", "call utha lo",
  "YouTube pe X search karo". Anything else, or an unclear contact, goes to the AI.
- **Voice in Settings:** pick an installed Hindi/English voice, speed and pitch, and press "Sunke dekho". This is the fallback voice since Phase 4.
- The assistant name is in Settings. Waking by name ("Hey <name>") is not in this version yet.

## Set up
1. Get free keys (no card): Gemini at aistudio.google.com/apikey, Groq at console.groq.com/keys, OpenRouter at openrouter.ai/keys.
   Claude (paid) at console.anthropic.com is optional.
2. In the app: Settings > AI providers > paste each key > press Test > Save.
3. Permissions wizard > allow Microphone, Contacts, Phone and SMS.
Free limits are small and change without notice; check them in each provider's own dashboard.
The default model names are starting points. If Test says model not found, copy a current model name from the provider's site.
Test only checks the key and the model name, not tool calling. Try "Rahul ko SMS bhejo ..." for that.

## Fast command tests (work with no key at all)
| Say | Expected |
|---|---|
| "YouTube kholo" | Opens YouTube |
| "Rahul ko call karo" | One matching contact: asks, calls after "haan". Several: goes to AI (needs a key) |
| "YouTube pe Arijit Singh search karo" | Opens YouTube results |
| "call kaat do" | Ends the call |

## Test (use your own second number or a friend who knows you are testing)
| Say | Expected |
|---|---|
| "Rahul ko call karo" | Asks which Rahul if several, then confirms, calls after "haan" |
| "राहुल को call लगाओ" | Same contact as above |
| "Mummy ko WhatsApp video call karo" | Confirms, then WhatsApp video call |
| "Rahul ko SMS bhejo: 5 minute mein aa raha hoon" | Reads the message, sends after "haan" |
| Answer "nahi", or stay silent for 30 seconds | Nothing is called or sent |
| Type "call kaat do" during a call | Call ends |

## Test screen control (enable Accessibility in the wizard first)
| Say | Expected |
|---|---|
| "Rahul ko WhatsApp bhejo: aa raha hoon" | Opens chat, types, asks, sends after "haan" |
| "Instagram pe <username> ko follow karo" | Opens profile, asks, follows |
| "YouTube kholo aur pehla video chalao" | Reads the screen and taps |
| Volume-down long press, overlay STOP or notification STOP | Task ends at once |

## Troubleshooting
- "Speech recognition nahi mila": install/enable the Google app and set it as the voice input service.
- Hindi not recognised / error 12 or 13: download the Hindi voice pack in Google's voice typing settings.
- No Hindi voice in replies: Settings > Text-to-speech > install Hindi voice data.
- API error 401/403: wrong key. 429: limit reached (next provider is tried). 404 or "model not found": fix the model name. 400 about credit (Claude): add billing credit.
- "Not opened: ... background": you left the app while it was thinking. Come back and repeat.
  This limit is addressed in later phases (overlay/accessibility).
- Gradle sync fails: File > Settings > Build Tools > Gradle > set Gradle JDK to 17 or 21.

- Contact search finds nothing: check the Contacts permission, and that the contact has a phone number.
- WhatsApp call says no entry: WhatsApp needs contact permission and sync. Check the contact in the phone's
  Contacts app shows "Voice call" under WhatsApp. WhatsApp Business is not supported yet.
- SMS fails: set a default SIM for SMS. Carrier charges apply.

## Screen control rules
- Works only in apps switched on in Settings. Settings, installers and this app are never controllable.
- Send, Follow, Pay, Delete and similar buttons need your confirmation. Detection reads button labels and ids
  in English and Hindi; it is a safety net, not a guarantee. Watch the screen.
- One message or follow per command; 20 per app per day by default; 1.5-6 s delays in social apps.
- Automating WhatsApp, Instagram, Snapchat or LinkedIn can break their terms and get an account restricted,
  even with these limits.
- Password fields are never typed into; text that looks like an OTP is hidden before upload.

## Limits
- Telegram and Instagram need the exact username. A 10-digit WhatsApp number is assumed to be Indian (+91).
- Snapchat and some custom screens expose little to accessibility and may not work.
- During a call, voice commands may not work. speaker_on is best effort.
- If the accessibility service gets switched off, apply the battery steps in the wizard and enable it again.

## Troubleshooting (voice)
- "Mic shuru nahi hua": allow Microphone in the wizard, and close any app using the mic.
- Upload says HTTP 401 with a message about cloning or subscription: your ElevenLabs plan does not include Instant Voice Cloning.
- HTTP 401 with invalid key text: key pasted wrongly. HTTP 402/429: quota or limit used up.
- Reply is in the phone voice and Home shows a red note: read the note, it holds the real error. Wait 45 s or fix the cause.
- Hindi sounds odd: use a multilingual model (default `eleven_multilingual_v2`), record the Hindi lines clearly, and raise Similarity a little.
- The clone sounds flat: lower Stability. Sounds unstable or odd: raise it.

## Privacy and limits
- Recordings stay in the app's private storage and go to ElevenLabs only when you press the upload button.
- Every spoken reply's text goes to ElevenLabs to be turned into audio, unless the reply is cached, long, or the phone voice is used.
- ElevenLabs bills by characters. The cache and the 800-character limit reduce that; check usage in their dashboard.
- Only record your own voice. The app only accepts recordings made inside it, and asks for consent each time a voice is created.
- Audio output uses the "assistant" volume channel, which on most phones follows the media volume.
- Phases 4 and 5 were written without being compiled or run on a phone (no Android SDK available while writing).
  If Gradle shows an error, send me the exact message and I will fix it.

## Coming later (Phase 6)
Wake word by name, home-screen widget, background reliability and battery-optimisation step, logs screen, optional proxy mode, final checklist.
Not built yet: web search, weather and page reading tools; per-app override for banking notifications (they are always blocked).
