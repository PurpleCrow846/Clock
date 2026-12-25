> **Unofficial Fork Notice:** This is an unofficial fork of [Fossify Clock](https://github.com/FossifyOrg/Clock) by [Fossify](https://www.fossify.org), licensed under GPLv3. All credit for the original app goes to Fossify and its contributors.  
> **Modifications (Dec 24, 2026, PurpleCrow):**
> - Persisted skipped upcoming-alarm occurrences across app restarts, reboots, and time changes, and fixed single-weekday repeating alarms to advance by 7 days when skipped.
> - Fixed deleting a ringing alarm so it immediately stops sound, vibration, and notification, and updated `AlarmService` to handle stop/dismiss/timeout actions even when the alarm row has been deleted (upstream #406).
> - Serialized alarm scheduling, cancellation, and snoozing under a lock with database re-reads and an `isEnabled` guard in `AlarmService`, preventing switched-off snoozed alarms from ringing.
> - Added a future trigger buffer when rescheduling repeating alarms on trigger so slightly early `AlarmManager` delivery cannot re-arm the same minute and cause a second ring on fast dismissal (upstream #317).
> - Persisted concrete target local dates for non-repeating alarms so "tomorrow" alarms do not drift across midnight when rescheduled, and updated their list label to switch to "Today" after midnight (upstream #293).
> - Fixed `EditAlarmDialog` so editing an existing disabled alarm preserves its disabled state and creating a new alarm defaults to non-repeating instead of copying repeat days from the last saved alarm.
> - Changed the debug build's launcher name from `Clock_debug` to `Clock`.
> **Modifications (December 25, 2026, PurpleCrow):**
> - Added opt-in `RELEASE_APP_ID_SUFFIX` Gradle property support and enabled resource shrinking for publishing R8-optimized, non-debuggable release APKs.
> - Kept the Commons `AlarmSound` model, and the Commons contact `Email`, `Address`, `Event`, and `IM` models, so Gson can still read saved alarm sounds and local contact details after R8 minification.

# Fossify Clock
<img alt="Logo" src="graphics/icon.webp" width="120" />

<a href='https://play.google.com/store/apps/details?id=org.fossify.clock'><img alt='Get it on Google Play' src='https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png' height=80/></a> <a href="https://f-droid.org/packages/org.fossify.clock/"><img src="https://fdroid.gitlab.io/artwork/badge/get-it-on-en.svg" alt="Get it on F-Droid" height=80/></a> <a href="https://apt.izzysoft.de/fdroid/index/apk/org.fossify.clock"><img src="https://gitlab.com/IzzyOnDroid/repo/-/raw/master/assets/IzzyOnDroid.png" alt="Get it on IzzyOnDroid" height=80/></a>

Introducing Fossify Clock – the ultimate timekeeping companion designed to enhance your daily routines and promote better sleep habits. With a multitude of functions tailored to your needs, Fossify Clock seamlessly integrates into your life, offering unparalleled convenience and versatility.

**⌚ MULTIFUNCTIONAL TIMEKEEPING:**  
Experience the power of versatile time management with Fossify Clock. From serving as a clock widget to functioning as an alarm clock and stopwatch, this app is your go-to tool for regulating your daily activities and improving your overall lifestyle.

**⏰ FEATURE-RICH ALARM:**  
Wake up refreshed with Fossify Clock's comprehensive alarm features. Set multiple alarms with options like day selection, vibration toggle, custom labels and ringtone customization. Enjoy gradual volume increase and a customizable snooze button for a pleasant waking experience. With a user-friendly interface, setting up alarms has never been easier.

**⏱️ CONVENIENT STOPWATCH:**  
Track your activities with precision using Fossify Clock's stopwatch function. Measure longer periods or individual laps effortlessly. You can also sort your laps in ascending or descending order.

**⏳ PRECISE TIMER FUNCTIONALITY:**  
Stay on top of your tasks with Fossify Clock's versatile timer feature. Customize ringtone preferences, toggle vibrations, and pause countdowns to suit your needs. Whether you're timing cooking intervals, managing study sessions, or ensuring timely breaks, Fossify Clock has you covered with precision and ease.

**🌈 CLOCK WIDGET WITH CUSTOMIZABLE FEATURES:**  
Transform your home screen with Fossify Clock's customizable clock widget. Adjust text color, background color, and transparency. Choose between analog or digital clock to suit your style and easily access essential time information at a glance.

**🎨 CUSTOMIZABLE INTERFACE AND THEMES:**  
Enjoy a personalized experience with Fossify Clock's material design and dark theme options. Tailor the app to your preferences with customizable colors and themes, enhancing usability and reducing eye strain, especially in low-light environments.

**🔒 PRIVACY-FIRST APPROACH:**  
Rest assured knowing your privacy is protected with Fossify Clock's offline operation. Experience maximum privacy, security, and stability without sacrificing functionality or convenience.

**🌐 AD-FREE & OPEN-SOURCE:**  
Say goodbye to intrusive ads and unnecessary permissions. Fossify Clock is ad-free, fully open-source, and grants you complete control over your timekeeping experience.

Upgrade your time management skills, optimize your routines, and prioritize better sleep with Fossify Clock. Download now and take control of your time like never before.

➡️ Explore more Fossify apps: https://www.fossify.org<br>
➡️ Open-Source Code: https://www.github.com/FossifyOrg<br>
➡️ Join the community on Reddit: https://www.reddit.com/r/Fossify<br>
➡️ Connect on Telegram: https://t.me/Fossify

<div align="center">
<img alt="App image" src="fastlane/metadata/android/en-US/images/phoneScreenshots/1_en-US.png" width="30%">
<img alt="App image" src="fastlane/metadata/android/en-US/images/phoneScreenshots/2_en-US.png" width="30%">
<img alt="App image" src="fastlane/metadata/android/en-US/images/phoneScreenshots/3_en-US.png" width="30%">
</div>

