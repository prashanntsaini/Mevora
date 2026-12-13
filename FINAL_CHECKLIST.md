# Final checklist — My Assistant (v0.8, Phase 7A)

## A. Before the first run
- [ ] Android Studio opens the project, Gradle sync is green (Porcupine downloads from Maven Central)
- [ ] Phone: Developer options > USB debugging; Run, or install `app-debug.apk`
- [ ] Settings: at least one AI key (or the proxy), name, language
- [ ] Setup wizard: every row ticked, especially Microphone, Accessibility, Notification access, Display over other apps, Battery optimization
- [ ] "Restricted setting" step done if Accessibility or Notification access was greyed out
- [ ] Phone brand guide done (Autostart on, battery No restrictions, app locked in Recent apps)

## B. Quick tests, one per phase
- [ ] P1 "YouTube par Arijit Singh ke gaane search karo", "WhatsApp kholo"
- [ ] P2 "Rahul ko call karo" (asks Haan/Nahi), "Rahul ko SMS bhejo ..." (asks first)
- [ ] P3 "Instagram par X ko follow karo" (allowed app, overlay with STOP); volume-down long press stops
- [ ] P4 Voice Studio consent + recording + upload; reply in your voice; airplane mode falls back to phone voice
- [ ] P5 timer, alarm, reminder, calendar, notifications, memory, one macro
- [ ] P6 wake word, widget, notification button, Logs, (optional) proxy
- [ ] P7A Settings > Look > Preview shows all 5 states; glow follows your voice; Haan/Nahi card works over another app and inside the app

## C. Safety checks
- [ ] Message, call, install always ask first; "Nahi" cancels
- [ ] STOP works from: STOP pill on the card, notification, volume-down long press, Home screen button
- [ ] Banking / payment apps are not in the allowed apps list; OTPs are not read aloud
- [ ] Logs > Sab delete empties the log; Skills > notes delete works; Voice Studio > delete voice removes the clone
- [ ] Locked phone + wake word = nothing happens

## D. Known limits (honest list)
- Wi-Fi on Android 10+ and Bluetooth on Android 13+ cannot be switched by a normal app; the assistant opens the panel and says you must tap.
- The wake word cannot restart by itself after a reboot on Android 14+; one tap on the notification is needed.
- Wake word does not run while the phone is locked (deliberate).
- Social apps change their screens; screen control can break after an app update. Daily caps and delays are there to protect your accounts.
- Contacts use the phone's contact data; WhatsApp call by contact depends on WhatsApp's own contact rows and falls back to screen control.
- Free AI providers may log your text; do not say private things to them.
- Memory uses plain SQLite instead of Room, and manual wiring instead of Hilt (fewer build plugins that can fail).

## E. Master-prompt items NOT built (so you can decide)
- web_search / read_page / get_weather / get_time / summarize_text tools (the AI can still answer from its own knowledge, and open_url opens pages)
- Whisper API fallback for speech-to-text (only Android SpeechRecognizer is used)
- READ_SMS, READ_CALL_LOG, CAMERA, READ_MEDIA_IMAGES and ACCESS_FINE_LOCATION are not requested, because no feature uses them yet
- Hindi/English toggle of the wizard text: the wizard shows both languages together

## E2. Phase 7 steps still to do
- 7B information tools, Whisper fallback, SMS/call log; 7C daily helpers, conversation mode, barge-in, offline commands; 7D routines, recipes, app lock, dashboard, backup, voice match

## F. Troubleshooting quick list
- Accessibility gets killed: re-enable it, lock the app in Recent apps, battery No restrictions
- Mic stops in background: wake word notification must be visible; battery + autostart guide
- Speech recognizer not available: install/enable the Google app and the Hindi/English voice packs
- Contact search finds nothing: Contacts permission; try the English or the Hindi spelling
- WhatsApp call fails: WhatsApp must be installed and the contact must have WhatsApp; screen control must be on
