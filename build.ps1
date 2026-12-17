<#
.SYNOPSIS
    Build script for arch on Windows

.DESCRIPTION
    This script builds the project and creates native Windows installers (MSI).

.PARAMETER Configuration
    Build configuration: Debug or Release (default: Release)

.PARAMETER Target
    Build target: run, build, package, test, clean (default: build)

.PARAMETER SkipTests
    Skip running tests (default: false)
#>

param(
    [ValidateSet('Debug', 'Release')]
    [string]$Configuration = 'Release',
    
    [ValidateSet('run', 'build', 'package', 'test', 'clean', 'packageAll')]
    [string]$Target = 'build',
    
    [switch]$SkipTests
)

$ErrorActionPreference = 'Stop'

# Colors for output
$Green = [ConsoleColor]::Green
$Yellow = [ConsoleColor]::Yellow
$Red = [ConsoleColor]::Red
$Cyan = [ConsoleColor]::Cyan

function Write-Status($message, $color = $Cyan) {
    Write-Host "[$(Get-Date -Format 'HH:mm:ss')] $message" -ForegroundColor $color
}

function Write-Error($message) {
    Write-Host "[$(Get-Date -Format 'HH:mm:ss')] ERROR: $message" -ForegroundColor $Red
}

function Write-Success($message) {
    Write-Host "[$(Get-Date -Format 'HH:mm:ss')] $message" -ForegroundColor $Green
}

# Check prerequisites
function Check-Prerequisites {
    Write-Status "Checking prerequisites..."
    
    # Check Java
    $javaVersion = java -version 2>&1 | Select-String 'version'
    if (-not $javaVersion) {
        Write-Error "Java not found. Please install JDK 21+"
        exit 1
    }
    Write-Status "Java: $($javaVersion.Line.Trim())"
    
    # Check Gradle wrapper
    if (-not (Test-Path "gradlew.bat")) {
        Write-Error "Gradle wrapper not found. Run from project root."
        exit 1
    }
    
    # Check Visual Studio Build Tools (for JNA)
    $vswhere = "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe"
    if (Test-Path $vswhere) {
        $vsInstance = & $vswhere -latest -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
        if ($vsInstance) {
            Write-Status "Visual Studio Build Tools found: $vsInstance"
        } else {
            Write-Status "Visual Studio Build Tools not found (JNA may fail to compile)" -Color $Yellow
        }
    } else {
        Write-Status "vswhere not found (Visual Studio Build Tools may not be installed)" -Color $Yellow
    }
}

# Run gradle command
function Invoke-Gradle {
    param([string[]]$Arguments)
    
    $cmd = ".\gradlew.bat $($Arguments -join ' ')"
    Write-Status "Running: $cmd"
    
    $exitCode = 0
    try {
        & cmd /c $cmd
        $exitCode = $LASTEXITCODE
    } catch {
        $exitCode = 1
    }
    
    if ($exitCode -ne 0) {
        Write-Error "Gradle command failed with exit code $exitCode"
        exit $exitCode
    }
}

# Main
Write-Status "Skydive Replacement Build Script"
Write-Status "Configuration: $Configuration"
Write-Status "Target: $Target"

Check-Prerequisites

switch ($Target) {
    'clean' {
        Invoke-Gradle @('clean')
        Write-Success "Clean completed"
    }
    
    'test' {
        $args = @('test', "--configuration=$Configuration")
        if ($SkipTests) { $args += '-x test' }
        Invoke-Gradle $args
        Write-Success "Tests completed"
    }
    
    'build' {
        $args = @('build', "--configuration=$Configuration")
        if ($SkipTests) { $args += '-x test' }
        Invoke-Gradle $args
        Write-Success "Build completed"
    }
    
    'run' {
        Invoke-Gradle @(':desktopApp:run', "--configuration=$Configuration")
    }
    
    'package' {
        # Build first
        $args = @('build', "--configuration=$Configuration")
        if ($SkipTests) { $args += '-x test' }
        Invoke-Gradle $args
        
        # Package MSI
        Invoke-Gradle @(':desktopApp:packageMsi', "--configuration=$Configuration")
        Write-Success "MSI package created in desktopApp/build/compose/binaries/main/msi/"
    }
    
    'packageAll' {
        $args = @('build', "--configuration=$Configuration")
        if ($SkipTests) { $args += '-x test' }
        Invoke-Gradle $args
        
        Write-Status "Creating all platform packages..."
        
        # Note: On Windows, only MSI can be built natively
        # For other platforms, use GitHub Actions or cross-compile
        Invoke-Gradle @(':desktopApp:packageMsi', "--configuration=$Configuration")
        
        Write-Success "Windows MSI package created"
        Write-Status "For macOS DMG/Linux packages, run on respective platforms or use CI"
    }
    
    default {
        Write-Error "Unknown target: $Target"
        exit 1
    }
}

Write-Success "Done!"