<div align="center">

<img src="docs/banner.png" alt="LudoKing Smart Controller Banner" width="100%" />

<h1>LudoKing Smart Controller</h1>

<a href="https://git.io/typing-svg">
  <img src="https://readme-typing-svg.demolab.com?font=Segoe+UI&weight=600&size=20&duration=3200&pause=1000&color=FBE375&center=true&vCenter=true&width=680&lines=Offline+Ludo+King+Mod+with+Covert+Smart+Remote;Provably+Fair+HMAC-SHA256+Dice+%E2%80%A2+Endgame+Suspense;On-Device+%E2%80%A2+Wi-Fi+Auto-Connect+%E2%80%A2+Bluetooth+RFCOMM" alt="Animated Tagline" />
</a>

<p>
  <img src="https://img.shields.io/badge/Platform-Android%205.0%2B%20(API%2021)-A3F77B?style=for-the-badge&logo=android&logoColor=111318" alt="Android" />
  <img src="https://img.shields.io/badge/Mode-Offline%20Only-FBE375?style=for-the-badge" alt="Offline Mode" />
  <img src="https://img.shields.io/badge/Remote-Local%20%7C%20Wi--Fi%20%7C%20Bluetooth-9DE2FC?style=for-the-badge" alt="Remote Modes" />
  <img src="https://img.shields.io/badge/Package-app.ludo.atharva-D4B8FF?style=for-the-badge" alt="Package" />
</p>

<p>
  An offline Android Ludo King mod with a hidden, minimal <strong>Bento Smart Remote</strong> built directly into the game. Control dice outcomes, target-loser rigging, and match flow either on the same device or remotely from a second phone over <strong>Wi-Fi</strong> or <strong>Bluetooth</strong>.
</p>

</div>

---

## How to Access & Use Remote

<div align="center">
  <img src="docs/how-to-access-remote.gif" alt="How to Access Ludo Remote" width="760" />
</div>

- **How to Open**: **Tap & hold** the top-right **FREE** treasure chest on the Home screen for ~1 second — the **Bento Remote** opens directly.
- **Same Device OR Different Device**:
  - **Same Device (`Local` mode)**: Pre-set Fixed Dice (`1–6`), Target Loser, or Auto-Move right on the phone you are playing on.
  - **Different Device (`Wi-Fi` or `Bluetooth`)**:
    - **Wi-Fi**: Open the game on Phone A and the Remote on Phone B on the same Wi-Fi/hotspot — Phone B auto-discovers Phone A (via UDP beacon + parallel TCP subnet scan) or connects directly using Phone A's displayed **Device IP + PIN**.
    - **Bluetooth**: Tap **Scan** in the Remote's Bluetooth tab and tap Phone A's device name from the list to pair and connect directly via Classic Bluetooth RFCOMM.

---

## Screenshots

<div align="center">
  <table>
    <tr>
      <td align="center"><strong>Home Screen</strong></td>
      <td align="center"><strong>Game Board</strong></td>
      <td align="center"><strong>Bento Smart Remote</strong></td>
    </tr>
    <tr>
      <td><img src="assets/ss-1.png" alt="Home Screen" width="240" /></td>
      <td><img src="assets/ss-2.png" alt="Game Board" width="240" /></td>
      <td><img src="assets/ss-3.png" alt="Bento Remote" width="240" /></td>
    </tr>
  </table>
</div>

---

## Key Features

- **Hidden Covert Remote**: Opens only via long-press on the Home screen `FREE` icon — no visible floating overlay during normal gameplay.
- **Three Control Transports**:
  - **Local (In-App)**: Instant in-process control via `RemoteControllerHub`.
  - **Wi-Fi**: Local TCP socket server (`:8080`) with UDP broadcast discovery and parallel `/24` TCP subnet scan fallback.
  - **Bluetooth**: Classic Bluetooth RFCOMM server/client (`BluetoothConnection` / `BluetoothControllerClient`) for direct phone-to-phone control without Wi-Fi.
- **Target Loser & Fixed Dice**:
  - Lock any dice face (`1–6`), toggle **Auto-Move**, **Skip Turn**, **Pause/Resume**, or **Reset Match**.
  - Select a **Target Loser** mid-game so opponents get subtle capture opportunities (~58%) while the loser's rolls remain natural and unobtrusive.
- **Provably Fair RNG + Suspense Pacing**:
  - Powered by an **HMAC-SHA256** byte stream (`ProvablyFairDiceEngine`) with `uint32` rejection sampling.
  - Strict **no-3-consecutive-sixes** rule (enforced even when using the Remote), late-game pacing, and final-`1` tension.
- **Complete Ludo Rules & Smooth Animations**:
  - Same-color blockades (`2+` tokens on a normal square block opponent landings), safe-square coexistence, and full destination collision checks.
  - Hardware-accelerated reverse capture path animations, tap-through stacked token selection, and preloaded `SoundPool` audio.

---

## Technology Stack

| Layer | Technologies |
| :--- | :--- |
| **Language** | Java (Android) |
| **Build System** | Gradle `8.14.3`, Android Gradle Plugin `8.13.2`, JDK 17 |
| **SDK & UI** | `compileSdk 33`, `minSdk 21`, AndroidX, ConstraintLayout, Glide |
| **Networking** | Java TCP Sockets, UDP Discovery + `/24` Subnet Scan, Classic Bluetooth RFCOMM |
| **Dice & Rules Engine** | Custom `ProvablyFairDiceEngine` (HMAC-SHA256), `BoardCollisionRules` |
| **Testing** | JUnit 4 (`app/src/test/java`) |

---

## Project Structure

```text
LudoKing-Smart-Controller/
├── LudoKing-Controller/          # Complete Android Studio project
│   ├── app/src/main/java/app/ludo/atharva/
│   │   ├── HomeActivity.java     # Home screen UI, profile avatars & lobby host server
│   │   ├── MainActivity.java     # Game board, animations, dice & collision wiring
│   │   ├── controller/           # FloatingRemoteHelper, RemoteControllerHub
│   │   ├── engine/               # ProvablyFairDiceEngine, BoardCollisionRules
│   │   ├── network/              # ConnectionManager, Wi-Fi & Bluetooth RFCOMM
│   │   ├── protocol/             # Commands, Events, Serialization
│   │   └── ui/                   # StrokedTextView, ShimmerLogoView, GodRaysView
│   └── app/src/test/java/        # Unit tests for RNG, collision rules & protocol
├── assets/                       # Screenshots used in README
├── docs/                         # README banner & remote access GIF
├── .gitignore                    # Root Android/Gradle ignore rules
└── README.md
```

---

## Installation & Build Instructions

### Prerequisites
- **Android Studio** (JDK 17)
- **Android SDK 33** (`minSdk 21` / Android 5.0+)

### 1. Clone the Repository
```bash
git clone https://github.com/atharva-9423/LudoKing-Smart-Controller.git
cd LudoKing-Smart-Controller
```

### 2. Open in Android Studio
1. Open the **`LudoKing-Controller`** folder in Android Studio.
2. Let Gradle sync complete (uses Gradle `8.14.3` and JDK 17).
3. Connect an Android device (USB debugging enabled) or start an emulator, then click **Run**.

### 3. Build & Run Tests via CLI (Optional)
```powershell
cd LudoKing-Controller
.\gradlew.bat :app:compileDebugJavaWithJavac :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
```
The debug APK will be generated at:
`LudoKing-Controller/app/build/outputs/apk/debug/app-debug.apk`

---

<div align="center">
  <sub>Made by <a href="https://github.com/atharva-9423">atharva-9423</a> • <a href="LudoKing-Controller/LICENSE">MIT License</a></sub>
</div>
