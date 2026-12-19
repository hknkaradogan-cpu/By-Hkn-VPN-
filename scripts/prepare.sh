#!/usr/bin/env bash
# Prepares the OpenVPN engine (ics-openvpn) with the By-Hkn VPN app on top.
# Usage: scripts/prepare.sh <engine-dir>
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ENGINE="${1:-$ROOT/build/engine}"
COMMIT="$(cat "$ROOT/ENGINE_COMMIT")"

if [ ! -d "$ENGINE/.git" ]; then
  git clone https://github.com/schwabe/ics-openvpn.git "$ENGINE"
fi
git -C "$ENGINE" fetch --depth 1 origin "$COMMIT" || true
git -C "$ENGINE" checkout -f "$COMMIT"
git -C "$ENGINE" submodule update --init --depth 1 --jobs 4

# App files
cp -r "$ROOT/overlay/." "$ENGINE/"

# Only build the engine module; no Gradle plugin portal / jitpack needed
cat > "$ENGINE/settings.gradle.kts" <<'EOF'
pluginManagement { repositories { google(); maven(url = "https://repo1.maven.org/maven2") } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); maven(url = "https://repo1.maven.org/maven2"); maven(url = "https://jitpack.io") }
}
rootProject.name = "By-Hkn-VPN"
include(":main")
EOF
cat > "$ENGINE/build.gradle.kts" <<'EOF'
plugins { alias(libs.plugins.android.application) apply false }
EOF

# Version number = number of commits (grows with every change -> in-place updates)
VERSION_CODE="${VERSION_CODE:-$(git -C "$ROOT" rev-list --count HEAD 2>/dev/null || echo 1)}"
echo "versionCode $VERSION_CODE"

# Keep the VPN notification visible in the status bar and shade (was minimised)
sed -i 's/NOTIFICATION_CHANNEL_BG_ID = "openvpn_bg"/NOTIFICATION_CHANNEL_BG_ID = "hkn_vpn_on"/' \
  "$ENGINE/main/src/main/java/de/blinkt/openvpn/core/OpenVPNService.java"
sed -i 's/name, NotificationManager.IMPORTANCE_MIN)/name, NotificationManager.IMPORTANCE_LOW)/' \
  "$ENGINE/main/src/main/java/de/blinkt/openvpn/core/ICSOpenVPNApplication.java"

# App id, version, phone CPUs only
python3 - "$ENGINE/main/build.gradle.kts" "$VERSION_CODE" <<'EOF'
import sys,re
p=sys.argv[1]; vc=sys.argv[2]; s=open(p).read()
if True:
    s=re.sub(r'\n        applicationId = "com.byhkn.vpn"\n','\n',s)
    s=re.sub(r'\n        ndk \{ abiFilters[^\n]*\n','\n',s)
    s=s.replace('        minSdk = 23\n','        applicationId = "com.byhkn.vpn"\n        minSdk = 23\n        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }\n',1)
    s=re.sub(r'versionCode = \d+','versionCode = %s' % vc,s,1)
    s=re.sub(r'versionName = "[^"]*"','versionName = "1.0.%s"' % vc,s,1)
    s=s.replace('versionNameSuffix = "-o2"','')
open(p,'w').write(s)
EOF
echo "Engine ready at $ENGINE"
