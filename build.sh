#!/bin/bash
# Build script for arch on Linux/macOS

set -e

# Colors
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
RED='\033[0;31m'
CYAN='\033[0;36m'
NC='\033[0m' # No Color

CONFIGURATION="Release"
TARGET="build"
SKIP_TESTS=false

# Parse arguments
while [[ $# -gt 0 ]]; do
    case $1 in
        --config|-c)
            CONFIGURATION="$2"
            shift 2
            ;;
        --target|-t)
            TARGET="$2"
            shift 2
            ;;
        --skip-tests)
            SKIP_TESTS=true
            shift
            ;;
        -h|--help)
            echo "Usage: ./build.sh [options]"
            echo "Options:"
            echo "  --config, -c     Build configuration: Debug or Release (default: Release)"
            echo "  --target, -t     Build target: run, build, package, test, clean, packageAll (default: build)"
            echo "  --skip-tests     Skip running tests"
            echo "  -h, --help       Show this help"
            exit 0
            ;;
        *)
            echo "Unknown option: $1"
            exit 1
            ;;
    esac
done

log_status() {
    echo -e "[$(date '+%H:%M:%S')] ${CYAN}$1${NC}"
}

log_success() {
    echo -e "[$(date '+%H:%M:%S')] ${GREEN}$1${NC}"
}

log_warning() {
    echo -e "[$(date '+%H:%M:%S')] ${YELLOW}$1${NC}"
}

log_error() {
    echo -e "[$(date '+%H:%M:%S')] ${RED}$1${NC}"
}

check_prerequisites() {
    log_status "Checking prerequisites..."
    
    # Check Java
    if ! command -v java &> /dev/null; then
        log_error "Java not found. Please install JDK 21+"
        exit 1
    fi
    JAVA_VERSION=$(java -version 2>&1 | head -n 1)
    log_status "Java: $JAVA_VERSION"
    
    # Check Gradle wrapper
    if [[ ! -f "./gradlew" ]]; then
        log_error "Gradle wrapper not found. Run from project root."
        exit 1
    fi
    chmod +x ./gradlew
    
    # Platform-specific checks
    case "$(uname -s)" in
        Linux*)
            log_status "Platform: Linux"
            # Check for required libraries
            MISSING_LIBS=()
            for lib in pipewire-0.3 x11 xext xfixes xdamage xcomposite xtst atspi dbus-1 glib-2.0 gobject-2.0; do
                if ! ldconfig -p | grep -q "$lib"; then
                    MISSING_LIBS+=("$lib")
                fi
            done
            if [[ ${#MISSING_LIBS[@]} -gt 0 ]]; then
                log_warning "Missing system libraries: ${MISSING_LIBS[*]}"
                log_warning "Install with: sudo apt install libpipewire-0.3-dev libx11-dev libxext-dev libxfixes-dev libxdamage-dev libxcomposite-dev libxtst-dev libatspi2.0-dev libdbus-1-dev libglib2.0-dev"
            fi
            ;;
        Darwin*)
            log_status "Platform: macOS"
            # Check Xcode Command Line Tools
            if ! xcode-select -p &> /dev/null; then
                log_warning "Xcode Command Line Tools not installed. Run: xcode-select --install"
            fi
            ;;
    esac
}

run_gradle() {
    local args=("$@")
    log_status "Running: ./gradlew ${args[*]}"
    
    if ! ./gradlew "${args[@]}"; then
        log_error "Gradle command failed"
        exit 1
    fi
}

main() {
    echo -e "${CYAN}"
    echo "╔══════════════════════════════════════════════════════════════╗"
    echo "║           Skydive Replacement Build Script                   ║"
    echo "╚══════════════════════════════════════════════════════════════╝"
    echo -e "${NC}"
    
    log_status "Configuration: $CONFIGURATION"
    log_status "Target: $TARGET"
    
    check_prerequisites
    
    GRADLE_ARGS=("--configuration=$CONFIGURATION")
    if [[ "$SKIP_TESTS" == "true" ]]; then
        GRADLE_ARGS+=("-x" "test")
    fi
    
    case "$TARGET" in
        clean)
            run_gradle "clean"
            log_success "Clean completed"
            ;;
        test)
            run_gradle "test" "${GRADLE_ARGS[@]}"
            log_success "Tests completed"
            ;;
        build)
            run_gradle "build" "${GRADLE_ARGS[@]}"
            log_success "Build completed"
            ;;
        run)
            run_gradle ":desktopApp:run" "${GRADLE_ARGS[@]}"
            ;;
        package)
            run_gradle "build" "${GRADLE_ARGS[@]}"
            
            case "$(uname -s)" in
                Linux*)
                    run_gradle ":desktopApp:packageDeb" "${GRADLE_ARGS[@]}"
                    run_gradle ":desktopApp:packageRpm" "${GRADLE_ARGS[@]}"
                    run_gradle ":desktopApp:packageTarGz" "${GRADLE_ARGS[@]}"
                    log_success "Linux packages created in desktopApp/build/compose/binaries/main/"
                    ;;
                Darwin*)
                    run_gradle ":desktopApp:packageDmg" "${GRADLE_ARGS[@]}"
                    log_success "macOS DMG created in desktopApp/build/compose/binaries/main/dmg/"
                    ;;
            esac
            ;;
        packageAll)
            run_gradle "build" "${GRADLE_ARGS[@]}"
            
            log_status "Creating all platform packages..."
            
            case "$(uname -s)" in
                Linux*)
                    run_gradle ":desktopApp:packageDeb" "${GRADLE_ARGS[@]}"
                    run_gradle ":desktopApp:packageRpm" "${GRADLE_ARGS[@]}"
                    run_gradle ":desktopApp:packageTarGz" "${GRADLE_ARGS[@]}"
                    log_success "Linux packages created"
                    log_warning "For Windows MSI/macOS DMG, build on respective platforms or use CI"
                    ;;
                Darwin*)
                    run_gradle ":desktopApp:packageDmg" "${GRADLE_ARGS[@]}"
                    log_success "macOS DMG created"
                    log_warning "For Windows MSI/Linux packages, build on respective platforms or use CI"
                    ;;
            esac
            ;;
        *)
            log_error "Unknown target: $TARGET"
            echo "Valid targets: clean, test, build, run, package, packageAll"
            exit 1
            ;;
    esac
    
    log_success "Done!"
}

main "$@"