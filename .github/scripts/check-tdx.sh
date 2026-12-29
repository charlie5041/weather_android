#!/usr/bin/env bash
# 用 App 會帶的同一組 TDX 金鑰登入一次，並確認路況資料的格式；只提醒，不讓建置失敗。
# 不印出金鑰，也不印出登入拿到的 token。
set -u
TOKEN_URL="https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token"
BASE="https://tdx.transportdata.tw/api/basic/v2/Road/Traffic"

# 和 app/build.gradle.kts 一樣去掉空白與換行
id=$(printf '%s' "${TDX_CLIENT_ID:-}" | tr -d '[:space:]')
secret=$(printf '%s' "${TDX_CLIENT_SECRET:-}" | tr -d '[:space:]')
if [ -z "$id" ] || [ -z "$secret" ]; then
  echo "::warning::沒有設定 TDX_CLIENT_ID 或 TDX_CLIENT_SECRET，App 不會有路況與道路事件。"
  exit 0
fi

out=$(mktemp)
login() {
  curl -sS -m 20 -o "$out" -w '%{http_code}' "$TOKEN_URL" \
    --data-urlencode "grant_type=client_credentials" \
    --data-urlencode "client_id=$1" --data-urlencode "client_secret=$2"
}

code=$(login "$id" "$secret")
if [ "$code" != 200 ]; then
  reason=$(jq -r '.error // "無法解析"' "$out" 2>/dev/null)
  uuid='^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
  hint="請到 TDX 會員中心重新複製 Client Id 與 Client Secret"
  if [ "$(login "$secret" "$id")" = 200 ]; then
    hint="兩個值填反了，對調就能登入"
  elif [ "$id" = "$secret" ]; then
    hint="兩個值一樣，其中一個貼錯了"
  elif ! printf '%s' "$secret" | grep -qiE "$uuid"; then
    hint="$hint（TDX_CLIENT_SECRET 不是 UUID 格式，可能貼錯或少貼）"
  fi
  rm -f "$out"
  echo "::warning::TDX 登入失敗（HTTP $code，$reason）：$hint。"
  exit 0
fi
token=$(jq -r .access_token "$out")
rm -f "$out"
echo "::add-mask::$token"
echo "TDX 登入成功"

# 暫時：印出限制的標頭，和臺北的線形、即時資料，用來對照路線（合併前會拿掉）
for path in SectionShape/City/Taipei Live/City/Taipei; do
  curl -sS -m 30 --compressed -D /tmp/h -H "Authorization: Bearer $token" "$BASE/$path?\$format=JSON" > /tmp/o.json
  echo "== $path"; grep -i "ratelimit\|retry" /tmp/h
  n=$(basename "$(dirname "$(dirname "$path")")")
  jq -c '[.. | objects | select(has("SectionID")) | [.SectionID, (.Geometry // .CongestionLevel)]]' /tmp/o.json | gzip -9 | base64 -w 3000 | sed "s/^/DATA_$n /"
done
exit 0
