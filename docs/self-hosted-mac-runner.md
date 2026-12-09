# 在自己的 Mac 上跑 CI（self-hosted runner）

`.github/workflows/android.yml` 預設用 GitHub 的 `ubuntu-latest`。在 repo 變數 `CI_RUNNER` 設成 `mac` 之後，
`main` 的 push、手動執行、以及**本 repo 分支開的 PR** 會改在標籤為 `self-hosted` + `macOS` 的機器上跑。
來自 fork 的 PR 一律留在 GitHub 的機器，不會在你的 Mac 上執行。

> 這是公開 repo。GitHub 官方建議公開 repo 不要用 self-hosted runner，因為 PR 裡的程式碼（包含 Gradle 建置腳本）會直接在那台機器上執行。
> 上面的 fork 限制加上下面第 5 步的設定，是把風險降到「只有你自己和有寫入權限的人推的程式碼」會在 Mac 上跑。

## 1. Mac 上要先裝好的東西

- **Android SDK**：裝 Android Studio 一次，或只裝 command-line tools。確認 `~/Library/Android/sdk` 存在。
- **Python 3**（截圖縮圖步驟用，失敗也不影響建置）：macOS 內建的 `python3` 即可。
- Java 17 與 Node.js 不用自己裝，workflow 會用 `setup-java`／`setup-node` 下載。

## 2. 註冊 runner

1. 打開 <https://github.com/charlie5041/weather_android/settings/actions/runners/new>，作業系統選 **macOS**，架構選你的 Mac（Apple 晶片選 ARM64）。
2. 照頁面上的指令在終端機執行（下載、解壓、`./config.sh --url ... --token ...`）。
   - 問 runner group 時按 Enter。
   - 問名稱時隨意，例如 `charlie-mac`。
   - 問額外標籤時按 Enter 即可（`self-hosted`、`macOS` 是預設標籤）。
3. 在 runner 資料夾建立 `.env`，讓 Gradle 找得到 SDK：
   ```
   ANDROID_HOME=/Users/<你的帳號>/Library/Android/sdk
   ```
4. 安裝成背景服務，開機登入後自動啟動：
   ```
   ./svc.sh install
   ./svc.sh start
   ```
   回到 Settings → Actions → Runners，應該看到這台機器是綠色的 **Idle**。

## 3. 切換到 Mac

Settings → Secrets and variables → Actions → **Variables** 分頁 → New repository variable：

| Name | Value |
| --- | --- |
| `CI_RUNNER` | `mac` |

之後的建置就會在 Mac 上跑。要切回 GitHub 的機器，刪掉這個變數或改成別的值即可。

## 4. 要注意的事

- **Mac 要開著、連網、沒有睡眠**。Mac 不在線時，工作會一直排隊（最多 24 小時後失敗），不會自動改用 GitHub 的機器。出門前若需要發版，先把變數刪掉。
- 建置期間 Gradle 會吃滿 CPU 與好幾 GB 記憶體。
- Gradle 快取留在 `~/.gradle`，會慢慢變大，偶爾可以刪 `~/.gradle/caches` 重來。
- 簽章金鑰與 `google-services.json` 會在建置時寫到磁碟，workflow 最後一步會把它們刪掉。

## 5. 公開 repo 的安全設定（必做）

Settings → Actions → General → **Fork pull request workflows from outside collaborators**，選 **Require approval for all external contributors**。
這樣陌生人的 PR 要你按核准才會跑（而且仍然在 GitHub 的機器上跑）。
