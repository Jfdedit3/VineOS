#!/usr/bin/env python3
"""Stage a native alternate backend, only for the experimental APK."""
from pathlib import Path
import shutil,sys
root,native,overlay=map(Path,sys.argv[1:4])
def replace(p,old,new):
    p=root/p
    s=p.read_text()
    if old not in s: raise SystemExit("Missing anchor: "+str(p))
    p.write_text(s.replace(old,new,1))
libs=root/"app/src/main/jniLibs/arm64-v8a"
libs.mkdir(parents=True,exist_ok=True)
for name in ("libanbox.so","libproot.so"):
    if not (native/name).is_file(): raise SystemExit("Missing native library: "+name)
for f in native.glob("*.so"):
    target=libs/f.name
    if target.exists() and target.read_bytes()!=f.read_bytes(): raise SystemExit("Library collision: "+f.name)
    shutil.copy2(f,target)
shutil.copytree(overlay,root,dirs_exist_ok=True)
replace("app/build.gradle.kts",'versionName = "0.1.28-rootless"','versionName = "0.1.28-ananbox-experimental"')
replace("app/build.gradle.kts","versionCode = 29","versionCode = 30")
replace("app/build.gradle.kts","    implementation(libs.okhttp)",'    implementation(libs.okhttp)\n    implementation("org.apache.commons:commons-compress:1.27.1")\n    implementation("org.tukaani:xz:1.10")')
replace("app/src/main/AndroidManifest.xml","        <!-- Main activity -->",'''        <activity android:name="com.github.ananbox.VineAnanboxActivity"
            android:exported="false" android:process=":ananbox"
            android:configChanges="orientation|screenSize|keyboardHidden"
            android:theme="@android:style/Theme.Material.NoActionBar" />
        <receiver android:name="com.github.ananbox.VineBinderReceiver"
            android:exported="false" android:process=":ananbox" />
        <!-- Main activity -->''')
screen="app/src/main/java/com/hexadecinull/vineos/ui/screens/CreateInstanceScreen.kt"
replace(screen,"import androidx.compose.runtime.getValue","import androidx.compose.runtime.getValue\nimport androidx.compose.runtime.setValue")
replace(screen,"    val maxStorageMb = rememberMaxStorageMb()",'''    val maxStorageMb = rememberMaxStorageMb()
    var alternate by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val host = androidx.compose.ui.platform.LocalContext.current''')
replace(screen,"            VirtualizationEngineSection()",'''            VirtualizationEngineSection(alternate) { alternate = it }
            if (alternate) {
                Text("Ananbox uses its own ARM64 ROM and private storage. Stop other instances first.")
                Button(onClick = {
                    host.startActivity(android.content.Intent(host, com.github.ananbox.VineAnanboxActivity::class.java))
                }, modifier = Modifier.fillMaxWidth()) { Text("Create / open Ananbox guest") }
                return@Column
            }''')
f=root/screen
s=f.read_text()
start=s.index("@Composable\nprivate fun VirtualizationEngineSection(")
end=s.index("@Composable\nprivate fun SliderSetting(",start)
s=s[:start]+'''@Composable
private fun VirtualizationEngineSection(alternate: Boolean, select: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Virtualization engine", style = MaterialTheme.typography.titleMedium)
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = !alternate, onClick = { select(false) })
                    Column {
                        Text("Waydroid / Wayondroid", fontWeight = FontWeight.Bold)
                        Text("Default · existing engine")
                    }
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = alternate, onClick = { select(true) })
                    Column {
                        Text("Ananbox / PRoot", fontWeight = FontWeight.Bold)
                        Text("Native experimental engine · independent ROM")
                    }
                }
                Text("Twoyi and ReDroid are not integrated.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

'''+s[end:]
f.write_text(s)
