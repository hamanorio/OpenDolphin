#!/bin/zsh
# OpenDolphin 起動スクリプト
#   1. Docker のコンテナ (DB / WebORCA / Dolphinサーバー / PVTブリッジ) を起動
#   2. サーバーの応答を待つ
#   3. クライアントを "dolphin" モードで起動 (引数なしだと接続先が localhost:80 になりログイン不可)
# Finder でダブルクリック、またはターミナルから実行できます。

CLIENT_DIR="$HOME/opt/opendolphin-client"
JAVA="$HOME/opt/zulu8.98.0.201-ca-fx-jdk8.0.514-macosx_aarch64/Contents/Home/bin/java"
SERVER_URL="http://127.0.0.1:8080/openDolphin/resources/"
LOG="/tmp/opendolphin-client.log"
CONTAINERS=(dolphin-db orca dolphin-server orca-pvt-bridge)

# すでにクライアントが起動していれば前面に出して終了
if pgrep -f 'OpenDolphin.jar' >/dev/null; then
    echo "OpenDolphin クライアントはすでに起動しています。"
    osascript -e "tell application \"System Events\" to set frontmost of (first process whose unix id is $(pgrep -f OpenDolphin.jar | head -1)) to true" 2>/dev/null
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
cd "$CLIENT_DIR" || exit 1
nohup "$JAVA" -jar OpenDolphin.jar dolphin > "$LOG" 2>&1 &
disown
echo "起動しました。ログイン画面で admin / admin を入力してください (英数入力で)。"
