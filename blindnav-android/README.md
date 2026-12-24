# BlindNav Android prototype (v0.10)

**Assistive only. Not a substitute for a white cane or guide dog. Not safety-certified, not field-validated.**
Tests pass on a simulated Android. On a real phone (Galaxy S24+) only installing and starting the app, and an S O S that crashed in 0.5 (fixed since, not yet retested), have been seen. **Everything else is unproven on a phone.**

## Look and feel
The screens follow the BlindNav design canvas (obsidian, emerald, gold, titanium; Inter, Cinzel, Rajdhani, Orbitron fonts, all open-licence, bundled in `res/font`). Tokens are in `Brand.kt`; the animated YGGDRASIL emblem is `Emblem`. Animations stop when Android animations are off. The home screen has only three controls: speak, Ultimate Assistant, S O S (plus a small settings icon). Not in the app (designed only): the camera preview with detection overlays, the compass, the live transcript view, and Profile/History.

## Install and run
1. Easiest: open this folder in Android Studio and press Run with your phone connected (USB debugging on, Android 12+).
2. Or install the APK built here: `app/build/outputs/apk/debug/app-debug.apk` (about 97 MB, debug build).
   `adb install -r app/build/outputs/apk/debug/app-debug.apk`
3. Rebuild from a terminal: `gradlew.bat :app:assembleDebug` (needs JDK 17+ and the Android SDK; `local.properties` points at `C:/android-sdk`). The wrapper itself was generated but never run here; I built with a separately downloaded Gradle 8.9 at `C:\gradle-8.9`.
   On this PC Gradle only runs with JDK 21 plus `-Dsun.nio.ch.PipeImpl.noUnixDomainSockets=true` in `JAVA_TOOL_OPTIONS`; JDK 17 fails with "Unable to establish loopback connection".
4. Backend: put `blindnav.url=https://...` and `blindnav.key=...` (the register key) in `local.properties` before building. The app then has the server built in and cloud features are **on by default** (it says so at first start; "turn off cloud" stops it). Without them, cloud is off and the address can be typed in Settings. The key ends up inside the APK, so share the APK only with people you trust.

## What works (built)
| Feature | How | Needs internet? |
|---|---|---|
| Obstacle warnings | Camera → EfficientDet-Lite0 → rules in `core/HazardEngine.kt`. Tone + vibration first, then a short English phrase | No |
| Watchdog / dark | Says "Obstacle detection stopped" if frames stall; says "too dark" instead of staying silent | No |
| Voice commands | Safety words in English, Hindi, Kannada and Telugu are matched on the phone. Any other request in those languages is translated by the online AI and then treated like the English command; spoken replies of the app itself are English | Depends on phone speech engine; other languages yes |
| Read text | English and Hindi on-device (ML Kit). Kannada and Telugu via cloud OCR | Kannada/Telugu only |
| Describe / ask | Photo + question to your server's AI. Keeps the last 3 exchanges | Yes |
| Currency | On-device model plus the printed text, up to 3 looks; cloud guess only if both are unsure; always says "confirm by feel" | Optional |
| Navigation | Voice destination → place search → walking route → spoken turns, weak-GPS warning, off-route warning, arrival | Yes |
| SOS | Say "S O S", press volume down 3 times, or press the button. 5 s countdown (cancel with any volume key), then **WhatsApp opens on your first contact with the message and map link typed. Say "send"** and the app presses Send (needs the BlindNav accessibility service; otherwise press it by hand). It never sends without that word. No contact saved: WhatsApp asks which chat. No WhatsApp, or no internet: it calls. Phone locked: it calls, because WhatsApp cannot be used behind the lock screen. If there is nobody to call, 112 is put in the dialler for you to press call. A live location link is added if the server answers within 4 s; texts go out too if Twilio is set up | WhatsApp needs internet; call works offline |
| Live location link | Position goes to your server every ~15 s from the foreground service (screen off is fine); contacts open the link in any browser. "Stop sharing location" button or say "stop sharing" ends it | Yes |
| Volume keys | Down x3 = SOS, up x2 = interrupt and speak a command. In every app when the accessibility service is on; otherwise only while BlindNav is open | No |
| Background guidance | Foreground service + notification; guidance and navigation continue with the screen off | No / Yes for navigation |
| Getting out of a room | "Take me out" or "find the door": looks through the camera up to 10 times and says where it is (clock direction, steps, handle side). Uses online AI, which can be wrong | Yes |
| Remembered indoor ways | "Remember the way", walk it once, "save the way as exit". Later "take me out" or "take me to exit" plays it back by compass and step count; "take me back" reverses it. No GPS or map works indoors, so there is no position correction: good for a flat, poor over long distances or near steel and lifts | No |
| Where am I, saved places | "Where am I" gives the address and how exact it is; "save this place as home", then "take me home" | Address and route only |
| Finding the direction | When a route starts, and on "which way", says turn left or right until you face it. Leaving the route plans a new one | Yes |
| Everyday | "What time is it", "what day is it", "weather", "is the light on" (light sensor), "set an alarm for 6 30 am", "timer 10 minutes", "how far is it" on a route. Warns when the battery is low | Weather only |
| WhatsApp messages | "Message Amma saying I will be late": reads it back, opens the chat with the text typed, and sends only when you say "send" | Yes |
| Dark rooms, cut-off text | Switches the flash on for a photo when it is too dark; when reading, says which way to move the phone if text touches the edge | No |
| Counting money | "Count money", then "next note" for each one; speaks a running total. Unsure notes are not added | No |
| Calls | "Call Amma": emergency contacts, then the phone book; asks yes or no first. "Call ambulance" only prepares 112: Android does not let apps ring it | No |
| **Ultimate Assistant** (switch) | Reads the screen of any app as it changes, web pages included; says who a notification is from (only the sender while locked); always listens: "open YouTube", "tap search", "type hello", "scroll down", "back", "home", "summarise", "BlindNav, <question>". Passwords are never read or typed. Turn BlindNav on once in Android accessibility settings | Only for summarise and questions |
| Voice control | The big button switches the microphone on, and off again; it never switches itself on. Exceptions: the app asks a question, an S O S is running, or Ultimate Assistant is on. Leaving the app switches it off. Say "help" for the list. One "back" does not close the app, it takes two. Emergency contacts can be added by voice | Speech recognition may use internet |
| Settings / privacy | Language, speech speed, cloud on/off, server address, emergency contacts, delete all data | No |
| Speech priority | SOS > hazard > your request > navigation > ambient; lower never cuts off higher | No |

## Tests
`gradlew.bat :app:testDebugUnitTest`: 68 tests, all pass. 43 cover plain logic; 25 (`PhoneFlowTest`) run the app on a simulated Android: SOS opening WhatsApp, voice send, no-contact and no-WhatsApp cases, passwords never read, notifications. The home screen is drawn to `app/build/home.png`.
Backend: `python -m pytest -q` in `../backend`: 25 tests, all pass (AI, maps and SMS providers are mocked).
**Not tested:** anything that needs a phone, camera, microphone, GPS, speech engine, or the real AI/SMS/routing services.

## Not done, and known problems
- **Currency model:** 97.7 % right on 823 held-out photos (96.7 % turned sideways). At the confidence the app requires it answers 94 % of the time and is right in 99 % of those. Photos of the same source never sit on both sides of the split, but they come from one dataset, so expect less with real notes in real light. It does **not** know the new green 20 rupee note as a picture (only its printed text) and cannot detect fakes. Data: CC BY 4.0, doi 10.17632/48ympv8jjf.1.
- **Ultimate Assistant and voice send have not been tried on a real phone.** The microphone pauses while the app speaks, so interrupt with volume up twice. Silent notifications are not announced. Do not run it together with TalkBack: both would talk.
- **Hazard detection is limited:** COCO classes only. It will not recognise poles, potholes, open drains, stairs, auto-rickshaws, glass, or anything unknown. "Proximity" is how much of the frame an object fills, not metres. Thresholds in `HazardConfig` are uncalibrated guesses: tune them on your phone.
- **Background running (new, untested on a phone):** a foreground service keeps obstacle guidance (camera) and navigation (GPS) going with the screen off or the app in the background, with a permanent notification and a "Stop guidance" button. It must be started while the app is on screen, and it is **not restarted** if Android kills it (the app then says "Obstacle guidance stopped. Use your cane" if it can). Some phone makers kill background apps aggressively: exempt BlindNav from battery optimisation. Still **not** working with the screen off: volume-key SOS and reading/describe.
- **Navigation stops if you close the app screen** (swipe it away); only guidance survives that.
- **SOS limits:** the app cannot send SMS or WhatsApp messages by itself (Google Play restricts SMS; WhatsApp has no API for it). A WhatsApp SOS is only sent when someone presses Send, by voice or by hand: that is why the server text can also go out. Offline it can only open WhatsApp (if it has data) or call. WhatsApp's own "share live location" can only be started inside WhatsApp, and its longest option is 8 hours (from memory, unverified), so this app uses its own link instead. Text alerts need the server and a Twilio account. Test it with a contact who knows.
- **Live link needs a public server.** The link points at `BLINDNAV_PUBLIC_URL` on your server. On home Wi-Fi nobody outside can open it. The link only works while the phone has signal and the app is alive; if updates stop, the page shows how old the last position is.
- **Phone call vs WhatsApp:** only one app can come to the front. With WhatsApp selected the app does not also place a call.
- **Languages:** hazard phrases are English only. Other speech needs the matching voice installed in the phone's text-to-speech settings; if it's missing the app says so and falls back to English. Offline speech recognition for Kannada/Telugu is unconfirmed and often needs internet.
- **Security:** debug build, HTTP to your server is allowed (`usesCleartextTraffic`). The server login is anonymous with no device attestation. Fine for a test, not for release.
- **Not validated** in the dark, rain, glare, crowds, or with blind users or an orientation-and-mobility instructor. Do that before relying on it for anything.
- Model licence: `efficientdet_lite0.tflite` (Google MediaPipe bucket) licence is unconfirmed (third-party sources say Apache-2.0).

## First things to test (in a safe place, with a sighted helper)
1. Home screen with TalkBack on: can every button be reached and understood?
2. Live guidance indoors: does a person, chair, door, wall trigger? Count false alarms per minute. Check heat and battery after 10 minutes.
3. Tune `HazardConfig.urgentArea/cautionArea` and `LiveGuidance.DARK_LUMA`.
4. Read text (English, Hindi) with the server off, then Kannada/Telugu with it on.
5. Triple volume-down, then cancel by pressing a volume key. Then let one fire with a friend as the contact.
6. Navigation to a nearby place outdoors; compare spoken distances with reality.
7. Start guidance, turn the screen off, walk 5 minutes: do alerts continue? Does the notification stay? Does it survive 15+ minutes (battery optimisation)? Use the notification's Stop button and swipe the app away: does guidance behave as described?
