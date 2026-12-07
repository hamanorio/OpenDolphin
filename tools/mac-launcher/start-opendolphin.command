#!/bin/zsh
# OpenDolphin 起動スクリプト
#   1. Docker のコンテナ (DB / WebORCA / Dolphinサーバー / PVTブリッジ) を起動
#   2. サーバーの応答を待つ
#   3. クライアントを "dolphin" モードで起動 (引数なしだと接続先が localhost:80 になりログイン不可)
#   4. 書き起こしアプリ (medical_scribe, Streamlit :8501) を起動
# Finder でダブルクリック、またはターミナルから実行できます。
#
# 書き起こしアプリを起動しない場合:  NO_SCRIBE=1 ./start-opendolphin.command

CLIENT_DIR="$HOME/opt/opendolphin-client"
JAVA="$HOME/opt/zulu8.98.0.201-ca-fx-jdk8.0.514-macosx_aarch64/Contents/Home/bin/java"
SERVER_URL="http://127.0.0.1:8080/openDolphin/resources/"
LOG="/tmp/opendolphin-client.log"
CONTAINERS=(dolphin-db orca dolphin-server orca-pvt-bridge)

SCRIBE_DIR="$HOME/claude_exe/medical_scribe"
SCRIBE_PORT=8501
SCRIBE_LOG="/tmp/medical_scribe.log"
# 書き起こしアプリが「Dolphinに送る」で使うパスワード (ローカル環境の初期値 admin)
export DOLPHIN_PASSWORD="${DOLPHIN_PASSWORD:-admin}"

start_scribe() {
    [[ -n "$NO_SCRIBE" ]] && return
    if lsof -nP -iTCP:$SCRIBE_PORT -sTCP:LISTEN >/dev/null 2>&1; then
        echo "書き起こしアプリはすでに起動しています (http://localhost:$SCRIBE_PORT/)"
        return
    fi
    if [[ ! -x "$SCRIBE_DIR/.venv/bin/streamlit" ]]; then
        echo "書き起こしアプリが見つかりません ($SCRIBE_DIR)。スキップします。"
        return
    fi
    echo "書き起こしアプリを起動します (ログ: $SCRIBE_LOG)"
    (cd "$SCRIBE_DIR" && nohup .venv/bin/streamlit run app.py \
        --server.port $SCRIBE_PORT --server.headless true > "$SCRIBE_LOG" 2>&1 &)
    for i in {1..15}; do
        curl -s -o /dev/null -m 2 "http://localhost:$SCRIBE_PORT/" && break
        sleep 1
    done
    echo "書き起こしアプリ: http://localhost:$SCRIBE_PORT/ (Dolphin の「診察音声からSOAP」ボタンからも開けます)"
}

# すでにクライアントが起動していれば前面に出し、書き起こしアプリだけ確認して終了
if pgrep -f 'OpenDolphin.jar' >/dev/null; then
    echo "OpenDolphin クライアントはすでに起動しています。"
    osascript -e "tell application \"System Events\" to set frontmost of (first process whose unix id is $(pgrep -f OpenDolphin.jar | head -1)) to true" 2>/dev/null
    start_scribe
    exit 0
fi

# Docker Desktop の起動確認
if ! docker info >/dev/null 2>&1; then
    echo "Docker Desktop を起動しています..."
    open -a Docker
    for i in {1..60}; do
        docker info >/dev/null 2>&1 && break
        sleep 2
    done
    if ! docker info >/dev/null 2>&1; then
        echo "Docker が起動しませんでした。Docker Desktop を確認してください。"
        exit 1
    fi
fi

# コンテナ起動 (DB を先に)
for c in $CONTAINERS; do
    if [[ "$(docker inspect -f '{{.State.Running}}' $c 2>/dev/null)" != "true" ]]; then
        echo "コンテナ $c を起動しています..."
        docker start $c >/dev/null || { echo "$c の起動に失敗しました。"; exit 1; }
    fi
done

# Dolphin サーバーの応答待ち (最大約2分)
echo -n "Dolphin サーバーの起動を待っています"
for i in {1..60}; do
    code=$(curl -s -o /dev/null -w '%{http_code}' -m 3 "$SERVER_URL")
    [[ "$code" != "000" && "$code" != "404" && "$code" != "503" ]] && break
    echo -n "."
    sleep 2
done
echo

# クライアント起動
echo "OpenDolphin クライアントを起動します (ログ: $LOG)"
(cd "$CLIENT_DIR" && nohup "$JAVA" -jar OpenDolphin.jar dolphin > "$LOG" 2>&1 &)
echo "起動しました。ログイン画面で admin / admin を入力してください (英数入力で)。"

# 書き起こしアプリ起動
start_scribe
