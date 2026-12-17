# arch

A cross-platform, open-source **Skydive replacement** - a voice and screen agent that lets you control your computer by talking to it.

Built with **Kotlin Multiplatform** + **Compose Multiplatform**, reusing the architecture from the Arch-AI voice assistant project.

## Features

- 🎤 **Voice Control** - Push-to-talk or wake word ("Hey Assistant")
- 🖥️ **Screen Awareness** - Continuous screen capture (30 FPS, change-detection)
- 🤖 **AI Planner** - Supports OpenAI, Anthropic, Gemini, OpenRouter, Ollama, LM Studio, vLLM
- 🛡️ **Safety Gate** - Confirmation before dangerous actions (send, delete, pay, credentials)
- ⌨️ **Instant Commands** - "scroll down", "click", "open Safari" run without model
- 🎨 **Four Modes**:
  - **Dry-run** - Simulates actions, shows what would happen
  - **Background** - Acts in target app, your mouse stays put
  - **Drive** - Uses real mouse/keyboard, you can take over
  - **Guide** - Explains & points, never clicks or types
- 🔌 **Freefall Protocol** - Compatible with Freefall brain server
- 📱 **Cross-Platform** - Windows, macOS, Linux (native)

## Architecture

```
┌─────────────────────────────────────────────────────────────┐
│                    Compose Multiplatform UI                   │
│  ┌─────────────┐  ┌─────────────┐  ┌─────────────┐          │
│  │  Screen     │  │  Command    │  │  Settings   │          │
│  │  Preview    │  │  Panel      │  │  Dialog     │          │
│  └─────────────┘  └─────────────┘  └─────────────┘          │
└──────────────────────────┬────────────────────────────────────┘
                           │
         ┌─────────────────┼─────────────────┐
         ▼                 ▼                 ▼
┌────────────────┐ ┌───────────────┐ ┌────────────────┐
│ Screen Capture │ │ Input Inject  │ │ Voice Assistant│
│ (Win32/CG/X11) │ │ (SendInput/   │ │ (STT/TTS/VAD/  │
│                │ │  CGEvent/XTest)│ │  Wake Word)   │
└───────┬────────┘ └───────┬────────┘ └───────┬────────┘
        │                  │                  │
        └──────────────────┼──────────────────┘
                           ▼
              ┌────────────────────────┐
              │    Session Manager     │
              │  (Orchestrates all)    │
              └───────────┬────────────┘
                          ▼
         ┌────────────────┼────────────────┐
         ▼                ▼                ▼
┌────────────────┐ ┌───────────────┐ ┌────────────────┐
│ Freefall       │ │ AI Orchestrator│ │ Command        │
│ Client (WS)    │ │ (Planner+Decider)│ │ Processor      │
└────────────────┘ └───────────────┘ └────────────────┘
```

## Quick Start

### Prerequisites

- **JDK 21+** (for Kotlin 2.0)
- **Gradle 8.5+** (included via wrapper)
- **Platform-specific**:
  - **Windows**: Visual Studio Build Tools (for JNA)
  - **macOS**: Xcode Command Line Tools (`xcode-select --install`)
  - **Linux**: `libpipewire-0.3`, `libx11`, `libatspi2`, `libdbus-1`

### Build & Run

```bash
# Clone
git clone https://github.com/yourusername/skydive-replacement
cd skydive-replacement

# Build all platforms
./gradlew build

# Run on current platform (development)
./gradlew :desktopApp:run

# Create native distributables
./gradlew :desktopApp:packageDmg      # macOS
./gradlew :desktopApp:packageMsi      # Windows
./gradlew :desktopApp:packageDeb      # Linux (Debian/Ubuntu)
./gradlew :desktopApp:packageRpm      # Linux (Fedora/RHEL)
./gradlew :desktopApp:packageTarGz    # Linux (generic)
```

### Configuration

Create `local.properties` in the root directory:

```properties
# AI Provider Keys
OPENAI_API_KEY=sk-...
ANTHROPIC_API_KEY=sk-ant-...
GEMINI_API_KEY=...
OPENROUTER_API_KEY=...

# Local AI (optional)
OLLAMA_BASE_URL=http://localhost:11434
LMSTUDIO_BASE_URL=http://localhost:1234
VLLM_BASE_URL=http://localhost:8000

# Whisper.cpp server (for local STT)
WHISPER_SERVER_URL=http://127.0.0.1:8178/v1/audio/transcriptions
```

## Usage

### Starting a Session

1. Launch the app
2. Grant permissions when prompted:
   - **Screen Recording** - Required for screen capture
   - **Accessibility** - Required for input injection (Drive mode)
   - **Microphone** - Required for voice input
3. Select mode (Dry-run/Background/Drive/Guide)
4. Click "Start Session" or press `Ctrl+Space` (push-to-talk)

### Voice Commands

**Instant commands** (no model, runs immediately):
- "scroll down" / "scroll up"
- "click" / "double click" / "right click"
- "next tab" / "previous tab"
- "zoom in" / "zoom out"
- "press ctrl+t" / "press enter"
- "type hello world"
- "open Safari" / "open Chrome" / "open https://github.com"

**AI commands** (sent to planner model):
- "Find the login button and click it"
- "Search for Kotlin Multiplatform tutorials"
- "Fill out this form with my info"
- "Take a screenshot of the error"

### Push-to-Talk

Hold `Ctrl+Space` (Windows/Linux) or `Cmd+Space` (macOS) while speaking.

### Wake Word

Enable in Settings → Voice → "Enable wake word"
Default: "Hey Assistant"

## Freefall Brain Integration

The app connects to a Freefall brain server via WebSocket:

```bash
# Start Freefall brain (Python)
pip install freefall
freefall serve --provider openrouter:anthropic/claude-haiku-5.5 --decider openai:gpt-6-luna

# Or use the built-in fake brain for testing (dry-run mode)
```

Default brain URL: `ws://127.0.0.1:8765/v1/session`

## Development

### Project Structure

```
skydive-replacement/
├── shared/                    # Kotlin Multiplatform shared code
│   ├── src/commonMain/        # Platform-agnostic code
│   │   ├── protocol/          # Freefall protocol implementation
│   │   ├── screen/            # Screen capture abstraction
│   │   ├── input/             # Input injection abstraction
│   │   ├── voice/             # STT/TTS/VAD/Wake word
│   │   ├── ai/                # AI provider clients
│   │   ├── command/           # Command parsing & execution
│   │   └── session/           # Session manager
│   ├── src/windowsMain/       # Windows implementations
│   ├── src/macosMain/         # macOS implementations
│   └── src/linuxMain/         # Linux implementations
├── desktopApp/                # Compose Multiplatform desktop UI
│   └── src/commonMain/
│       ├── ui/                # Compose components
│       └── Main.kt            # Entry point
└── build.gradle.kts           # Root build config
```

### Running Tests

```bash
# Unit tests
./gradlew :shared:test

# Integration tests (requires running brain)
./gradlew :shared:connectedCheck
```

### Adding a New AI Provider

1. Add provider to `AiProvider` enum in `AiProviders.kt`
2. Create client class extending `BaseHttpClient`
3. Register in `AiClient.create()`
4. Update settings UI in `SettingsDialog.kt`

### Platform-Specific Development

**Windows** (`shared/src/windowsMain/`):
- Uses JNA for Win32 API (BitBlt, SendInput)
- Screen capture: `WindowsScreenCapture.kt`
- Input injection: `WindowsInputInjection.kt`

**macOS** (`shared/src/macosMain/`):
- Uses Kotlin/Native cinterop for CoreGraphics/AppKit
- Screen capture: `MacosScreenCapture.kt` (ScreenCaptureKit)
- Input injection: `MacosInputInjection.kt` (CGEvent)

**Linux** (`shared/src/linuxMain/`):
- Uses JNA for X11 (XTest, MIT-SHM)
- Screen capture: `LinuxScreenCapture.kt` (X11 + Wayland portal)
- Input injection: `LinuxInputInjection.kt` (XTest + RemoteDesktop portal)

## Roadmap

- [ ] Wayland screen capture via PipeWire portal
- [ ] macOS ScreenCaptureKit implementation
- [ ] Accessibility provider (UI Automation / AT-SPI / AX)
- [ ] Local STT with Whisper.cpp / Piper TTS integration
- [ ] Routine/skill system
- [ ] MCP server for external agents
- [ ] Mobile companion app (Android/iOS)

## Credits

- **Freefall** - Protocol specification & reference implementation
- **Arch-AI** - Voice assistant architecture (STT/TTS/Command routing)
- **OpenAI Skydive** - Original concept
- **Kotlin Multiplatform** - Cross-platform framework
- **Compose Multiplatform** - Declarative UI

## License

MIT License - See [LICENSE](LICENSE) for details.

## Contributing

1. Fork the repository
2. Create a feature branch
3. Make your changes
4. Run tests: `./gradlew check`
5. Submit a pull request

## Support

- **Issues**: GitHub Issues
- **Discussions**: GitHub Discussions
- **Documentation**: Wiki (coming soon)