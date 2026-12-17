# AndroidスマホだけでJARVIS Wake APKをビルドする手順（GitHubアカウント必要）

**注意**：Ver.1.4は試作ソースです。APKが完成済みではありません。GitHub ActionsでAndroid APKをビルドし、実機で動作確認するための手順です。GitHubの標準ランナーは**公開リポジトリで無料**ですが、ソースコードが誰でも閲覧できる状態になります（このZIPには秘密情報は含まれていません）。Githubに個人的なファイル、APIキー、データベースを追加しないでください。

## 1. TermuxでGitHubの開発ツールを入れる

```
pkg install git gh unzip -y
```

ZIPファイル `JARVIS_WAKE_V14_SOURCE.zip` をAndroidのDownloadフォルダに入れたら以下を実行します。

```
mkdir -p ~/jarvis-wake-v14
unzip -o ~/storage/downloads/JARVIS_WAKE_V14_SOURCE.zip -d ~/jarvis-wake-v14
cd ~/jarvis-wake-v14
ls -a
```

`.github` と `app` と `build.gradle` が見えればOK。

## 2. GitHubにログイン（無料アカウント）

```
gh auth login --web
```

GitHub.com → HTTPS → Login with a web browser を選び、表示された**一時コードは自分のブラウザにだけ入力**します。コードやトークンをチャットへ送らないでください。

## 3. ソースをGitHubへ登録

```
cd ~/jarvis-wake-v14
git init -b main
git config user.name "JARVIS Builder"
git config user.email "jarvis-build@example.invalid"
git add .
git commit -m "Create JARVIS Wake alpha"
gh auth setup-git
gh repo create jarvis-wake-v14 --public --source=. --remote=origin --push
```

最後の `--public` はソース公開です。公開が嫌なら `--private` に変えてください。**非公開リポジトリのActionsには無料枠の上限がある**ので、料金の確認が必要です。既存のリポジトリ名と被ったら新しい名前に変えます。

## 4. APKを作る

GitHubアプリまたはChromeで自分のリポジトリを開き、Actionsタブで `Build JARVIS Wake APK (free public repo)` の実行結果を確認。push後に自動でビルドが始まる設定です。動いていなければ `Run workflow` を押してください。

Voskの日本語モデルZIP（約48MB）はビルド時に公式サイトから取得されます。APKサイズは大きくなります。

成功したらTermuxから、

```
cd ~/jarvis-wake-v14
gh run list --workflow build-apk.yml --limit 5
```

のリストで最新の成功した実行IDを確認し、`<RUN_ID>` を数字に置換してから、

```
gh run download <RUN_ID> -n JARVIS-WAKE-V14-debug-apk -D ~/storage/downloads/JARVIS_WAKE_APK
```

を実行します。スマホのファイルアプリで `Download/JARVIS_WAKE_APK/app-debug.apk` を開き、APKインストールの警告を確認のうえインストールします。

## 5. マイク待機の開始

1. 既存のTermux:Bootで `http://127.0.0.1:8765` が使えることを確認。
2. 新アプリ `JARVIS Wake 1.4` を開く。
3. マイク・通知を許可し「マイク待機を開始」をタップ。
4. 通知にマイク待機が表示されたら「ジャービス」と話す。
5. 「はい、お呼びでしょうか」と声が返り、通知が表示されるかを確かめる。
6. 認識から10秒以内に「YouTubeでメガテラゼロを検索して」などを話す。通知から結果ページを開く。

**重要：** Android 17はマイクのバックグラウンド起動を制限します。電源を入れ直した場合、TermuxのサーバーはBootで自動起動できますが、マイク待機はアプリを開いて手動で開始する必要があります。端末の省電力制御により、画面消灯中の待機が止まる可能性があります。

## 動かない場合

GitHub Actionsのエラーログ、またはスマホでの動作エラー画面を送ってください（**秘密のコードやGitHub認証情報は送らない**）。これらを使って試作を修正できます。
