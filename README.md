# PLATO Calendar Plus · Android

부산대학교 PLATO 과제의 마감일과 제출 상태를 월간 달력으로 확인하는 Android 앱입니다. 홈 화면 위젯으로 과제가 있는 날을 확인하고, 알림을 받을 시점을 일·시간·분 단위로 지정할 수 있습니다.

## 설치 및 시작

1. Android 8.0 이상 기기에서 [최신 Release](https://github.com/kbj830/plato-calendar-android/releases/latest)의 APK를 내려받아 설치합니다.
2. 앱에서 PLATO 계정을 연결합니다. 추가로 사용할 과제 사이트는 **설정 → 사이트 계정 관리**에서 등록하고 수집 결과를 확인합니다.
3. 일정 알림은 **설정 → 마감 알림**에서 편집합니다. 기기 캘린더에도 과제를 표시하려면 **캘린더에 등록**을 켭니다.

## 소스에서 빌드

Windows에서 Android Studio의 번들 JBR과 Android SDK Platform 35, Build-Tools 36.0.0을 사용합니다. SDK가 기본 위치에 없으면 `ANDROID_HOME`을 지정합니다. 저장소 루트에서 PowerShell로 실행합니다.

```powershell
New-Item -ItemType Directory -Force ../outputs | Out-Null
.\build.ps1
```

디버그 키로 서명한 APK가 `../outputs/PLATO-Calendar-Android.apk`에 생성됩니다.

## 라이선스

이 프로젝트에서 직접 작성한 코드는 **GNU General Public License v3.0 only** (`GPL-3.0-only`)로 배포합니다. [라이선스 전문](LICENSE) · [외부 구성요소 고지](THIRD_PARTY_NOTICES.md)
