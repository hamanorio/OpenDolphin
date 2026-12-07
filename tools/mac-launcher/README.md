# OpenDolphin クライアント（Mac ローカル環境）

> このフォルダは `~/opt/opendolphin-client/` に置いている起動スクリプトと README のコピーです。
> スクリプト内のパスは絶対パス（`$HOME/opt/...`）なので、どちらの場所から実行しても同じ動作をします。
> 内容を変更したときは両方を揃えてください。

## 起動方法

`start-opendolphin.command` を Finder でダブルクリックするか、ターミナルで実行します。

```bash
~/opt/opendolphin-client/start-opendolphin.command
```

ログイン情報：ユーザーID `admin` / パスワード `admin`
（パスワード欄は日本語入力がオンだと「あdみん」等に変換されるので、**英数入力**で入力してください）

## スクリプトの処理内容

1. **二重起動チェック** — クライアントがすでに起動していれば、ウィンドウを前面に出し、書き起こしアプリ（手順6）だけ確認して終了します。
2. **Docker Desktop の起動** — 停止していれば `open -a Docker` で起動し、最大約2分待ちます。
3. **コンテナの起動** — 停止しているものだけを次の順で `docker start` します。

   | コンテナ | 役割 | ポート |
   |---|---|---|
   | `dolphin-db` | PostgreSQL 9.6（Dolphin DB） | 5432（コンテナ内のみ） |
   | `orca` | WebORCA | 127.0.0.1:8000, 8210（CLAIM受信） |
   | `dolphin-server` | WildFly + OpenDolphin サーバー | 127.0.0.1:8080 |
   | `orca-pvt-bridge` | ORCA の受付/予約を Dolphin の受付リストへ転送 | — |

4. **サーバーの応答待ち** — `http://127.0.0.1:8080/openDolphin/resources/` が応答するまで最大約2分待ちます。
5. **クライアントの起動** — 次のコマンドをバックグラウンドで実行します。

   ```bash
   cd ~/opt/opendolphin-client
   ~/opt/zulu8.98.0.201-ca-fx-jdk8.0.514-macosx_aarch64/Contents/Home/bin/java -jar OpenDolphin.jar dolphin
   ```

   ログは `/tmp/opendolphin-client.log` に出力されます。

6. **書き起こしアプリの起動** — `~/claude_exe/medical_scribe` の Streamlit アプリを `http://localhost:8501/` で起動します
   （すでに起動していればスキップ）。

   ```bash
   cd ~/claude_exe/medical_scribe
   DOLPHIN_PASSWORD=admin .venv/bin/streamlit run app.py --server.port 8501 --server.headless true
   ```

   - ログは `/tmp/medical_scribe.log` に出力されます。
   - `DOLPHIN_PASSWORD` は「Dolphinに送る」で使う Dolphin のパスワードです。環境変数で別の値を指定すればそちらが使われます。
   - AmiVoice の APIキーはアプリのサイドバーで入力します。
   - Dolphin のカルテ画面「診察音声からSOAP」ボタンからも開けます。
   - 起動しない場合は `NO_SCRIBE=1 ./start-opendolphin.command` で実行します。

## 注意点

- **引数 `dolphin` は必須です。** 引数なしで起動すると i18n モードになり、接続先が `http://localhost`（ポート80）に固定されるため、
  ログイン時に「Unable to invoke request」（`HttpHostConnectException`）で失敗します。
- 接続先などの設定は `~/Library/Application Support/OpenDolphin/user-defaults.properties` に保存されています
  （`baseURI=http://127.0.0.1:8080`、施設ID `1.3.6.1.4.1.9414.70.1`）。
- アプリのデータ・ログは `~/OpenDolphin/` 以下です。

## 関連サービス（必要な場合のみ手動で起動）

- **WebORCA**：ブラウザで http://localhost:8000
- **AI要約**（サマリータブ「AI要約」）：ホストで Ollama を起動（`ollama serve`、モデル `gpt-oss:20b`）

## 停止

- クライアント：メニューから終了（または `pkill -f OpenDolphin.jar`）
- 書き起こしアプリ：`pkill -f 'streamlit run app.py'`
- コンテナ：`docker stop orca-pvt-bridge dolphin-server orca dolphin-db`
