# Build with Windows Android SDK build-tools 36 and Android Studio JBR.
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$sdk=$env:ANDROID_HOME
if(!$sdk){$sdk=Join-Path $env:LOCALAPPDATA 'Android/Sdk'}
$bt=Join-Path $sdk 'build-tools/36.0.0'
$platform=Join-Path $sdk 'platforms/android-35/android.jar'
$jbr=Join-Path $env:ProgramFiles 'Android/Android Studio/jbr'
$env:JAVA_HOME=$jbr
$out='../outputs/PLATO-Calendar-Android.apk'
$tmp=Join-Path ([IO.Path]::GetTempPath()) ('plato-build-'+[guid]::NewGuid())
New-Item -ItemType Directory -Force "$tmp/classes","$tmp/dex" | Out-Null
function run($exe,[string[]]$arguments) { & $exe @arguments; if($LASTEXITCODE){throw "$exe failed ($LASTEXITCODE)"} }
run "$bt/aapt2.exe" @('compile','--dir','res','-o',"$tmp/resources.zip")
run "$bt/aapt2.exe" @('link',"$tmp/resources.zip",'-o',"$tmp/base.apk",'-I',$platform,'--manifest','AndroidManifest.xml')
run "$jbr/bin/javac.exe" @('--release','8','-encoding','UTF-8','-classpath',"$platform;lib/jsoup-1.16.2.jar",'-d',"$tmp/classes",'src/kr/pnu/platocalendar/CalendarActivity.java','src/kr/pnu/platocalendar/DeadlineReceiver.java','src/kr/pnu/platocalendar/MonthWidget.java','src/kr/pnu/platocalendar/CalendarExport.java','src/kr/pnu/platocalendar/CourseSync.java','src/kr/pnu/platocalendar/PageRule.java','src/kr/pnu/platocalendar/RulePicker.java','src/kr/pnu/platocalendar/ExternalSite.java','src/kr/pnu/platocalendar/Accounts.java')
run "$jbr/bin/jar.exe" @('cf',"$tmp/classes.jar",'-C',"$tmp/classes",'.')
run "$bt/d8.bat" @('--min-api','26','--lib',$platform,'--output',"$tmp/dex","$tmp/classes.jar","lib/jsoup-1.16.2.jar")
run "$jbr/bin/jar.exe" @('uf',"$tmp/base.apk",'-C',"$tmp/dex",'classes.dex')
run "$bt/zipalign.exe" @('-f','4',"$tmp/base.apk","$tmp/aligned.apk")
$key=Join-Path $env:USERPROFILE '.android/debug.keystore'
if(!(Test-Path $key)){run "$jbr/bin/keytool.exe" @('-genkeypair','-keystore',$key,'-storepass','android','-keypass','android','-alias','androiddebugkey','-keyalg','RSA','-validity','10000','-dname','CN=Android Debug')}
run "$bt/apksigner.bat" @('sign','--ks',$key,'--ks-key-alias','androiddebugkey','--ks-pass','pass:android','--v4-signing-enabled','false','--out',$out,"$tmp/aligned.apk")
run "$bt/apksigner.bat" @('verify','--verbose',$out)

