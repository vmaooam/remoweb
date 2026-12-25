# TV 브라우저

Android TV에서 웹페이지를 열고 리모컨으로 영상을 보는 앱. 같은 APK를 TV와 태블릿에 설치한다.

- TV: 브라우저 + 영상 플레이어 (`BrowserActivity`, `PlayerActivity`)
- 태블릿: Chrome 공유 → "TV로 보내기" (`SendActivity`). 페이지 주소만 보낸다 (`PageServer`가 받음)

## 리모컨

| 키 | 웹페이지 | 전체화면 / TV 플레이어 |
|---|---|---|
| 방향키 | 커서 이동 (맨 위: 주소줄) | 좌우 10초 이동 |
| 확인 | 클릭, 빠르게 두 번: 전체화면 | 재생/일시정지 |

웹 전체화면에서는 위아래 키로 커서를 부른다.

전체화면이 아닌 웹페이지에서 영상이 감지되면 "TV 플레이어로 보기" 버튼이 뜬다.

## 설치

[release 브랜치](https://github.com/vmaooam/tv-buffer-player/tree/release)의 최신 APK를 TV와 태블릿에 설치한다. 이후에는 앱이 새 버전을 알려 준다.

## 영상이 멈출 때

TV 플레이어는 영상이 끊기면 페이지를 새로 열어 보던 곳부터 잇는다. 그래도 안 되면 오류를 표시한다.
태블릿 앱의 "TV 로그 가져오기"로 기록을 받아 볼 수 있다. 기록은 TV 안에만 저장되고, 연결 번호로 묶인 태블릿에만 내준다. 방문한 사이트 이름이 들어 있으므로 공유할 때 주의한다.

## 업데이트 배포

`release` 브랜치에 APK와 `version.json`을 올린다. 같은 서명 키로 만든 더 높은 versionCode여야 설치된다.

## 빌드

JDK 17, Android SDK 36, Gradle 8.14.

    gradle testDebugUnitTest assembleDebug

설치된 앱에 덮어 설치하려면 같은 서명 키(`~/.android/debug.keystore`)가 필요하다. 키는 저장소에 넣지 않는다.
