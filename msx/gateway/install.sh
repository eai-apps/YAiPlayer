#!/bin/bash
# MSX-шлюз на «Голландце». Ставит ТОЛЬКО своё: /opt/yai-msx и службу yai-msx (порт 8445, страницы плеера по http — 8088). Чужое не трогает.
# Повторный запуск = обновление (прежняя версия остаётся в /opt/yai-msx/backup). Откат: rollback.sh
set -u
D=/opt/yai-msx; PORT=8445; WEB=8088; IN=18890; NEW=/tmp/yai-msx-new; HOST=yairadio.duckdns.org
stop() { echo "СТОП: $1. Ничего не изменено."; exit 1; }
echo "== осмотр"; free -m | sed -n 1,2p; df -h / | tail -1; uptime
for f in msx-gateway ffmpeg ffprobe SHA256SUMS; do [ -s $NEW/$f ] || stop "нет файла $f"; done
(cd $NEW && sha256sum -c --quiet SHA256SUMS) || stop "файлы повреждены при копировании"
for p in $PORT $WEB $IN; do ss -tlnpH | grep ":$p " | grep -v msx-gateway | grep -q . && stop "порт $p занят"; done
FREE=$(df -m --output=avail / | tail -1); [ "$FREE" -ge 300 ] || stop "на диске свободно только $FREE МБ"
MEM=$(awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo); [ "$MEM" -ge 170 ] || stop "свободной памяти только $MEM МБ"
CRT=$(find /opt/yai-relay/data -name "$HOST.crt" -type f | head -1); KEY=${CRT%.crt}.key
[ -s "$CRT" ] && [ -s "$KEY" ] || stop "не найден сертификат $HOST"
snap() { systemctl list-units --type=service --state=running --no-legend --plain | awk '{print $1}' | grep -v -E "^(yai-msx|user@|session)" | sort; docker ps --format '{{.Names}}' 2>/dev/null | sort; }
echo "== журнал прежней версии (адресов в нём нет)"; journalctl -u yai-msx --since "-2 day" --no-pager -o short-iso 2>/dev/null | grep -E "client|failed|convert|probe|hls|ts |get |certificate|limit" | tail -300 | cut -c1-420
echo "== резервная копия"
B=/root/yai-backup/msx-$(date +%Y%m%d-%H%M%S); mkdir -p $B
snap > $B/services-before.txt; ss -tlnp > $B/ports-before.txt; cp -a /etc/systemd/system/yai-*.service $B/; cp -a /opt/yai-relay/Caddyfile $B/
[ -d $D/bin ] && cp -a $D/bin $B/yai-msx-bin; echo "$B"
echo "== установка"
mkdir -p $D/bin $D/tmp $D/pages; install -m 755 $NEW/msx-gateway $NEW/ffmpeg $NEW/ffprobe $D/bin/ ; rm -rf $NEW; chown nobody:nogroup $D/tmp $D/pages; chmod 700 $D/tmp $D/pages
# обрывки видео: в памяти, если её хватает, иначе на диске
if [ "$MEM" -ge 520 ]; then TMP=/run/yai-msx; MM=320M; else TMP=$D/tmp; MM=170M; fi
MB=110; echo "куски видео: $TMP, не больше $MB МБ; предел памяти $MM"
cat > /etc/systemd/system/yai-msx.service <<SV
[Unit]
Description=YAiPlayer MSX stream gateway (own service, port $PORT)
After=network-online.target yai-relay.service
Wants=network-online.target
[Service]
User=nobody
Group=nogroup
RuntimeDirectory=yai-msx
RuntimeDirectoryMode=0700
ExecStart=$D/bin/msx-gateway -listen :$PORT -inner 127.0.0.1:$IN -cert $CRT -key $KEY -bin $D/bin -tmp $TMP -maxmb $MB -jobs 5 -web :$WEB -webhost $HOST:$WEB -keep $D/pages
Restart=always
RestartSec=5
Nice=10
CPUWeight=30
CPUQuota=70%
MemoryMax=$MM
TasksMax=200
NoNewPrivileges=true
ProtectSystem=strict
ReadWritePaths=$D/tmp $D/pages
ProtectHome=true
PrivateDevices=true
ProtectKernelTunables=true
ProtectControlGroups=true
RestrictAddressFamilies=AF_INET AF_INET6 AF_UNIX AF_NETLINK
[Install]
WantedBy=multi-user.target
SV
systemctl daemon-reload; systemctl enable yai-msx >/dev/null 2>&1; systemctl restart yai-msx; sleep 3
echo "yai-msx: $(systemctl is-active yai-msx)"
echo "== проверка"
curl -s --max-time 8 --resolve $HOST:$PORT:127.0.0.1 -w " HTTP %{http_code} (сертификат верный)\n" https://$HOST:$PORT/health
curl -s --max-time 12 --resolve $HOST:$PORT:127.0.0.1 -o /dev/null -w "без билета -> %{http_code} (ждём 401)\n" "https://$HOST:$PORT/get?u=aHR0cDovL2EuYg"
curl -s --max-time 12 -o /dev/null -w "сайт проверки билетов -> %{http_code} (ждём 401)\n" https://yai-msx.pages.dev/api/check
curl -s --max-time 15 --resolve $HOST:$WEB:127.0.0.1 -o /dev/null -w "страница плеера по http -> %{http_code}, %{size_download} байт (ждём 200)\n" http://$HOST:$WEB/tv/
curl -s --max-time 15 --resolve $HOST:$WEB:127.0.0.1 http://$HOST:$WEB/tv/build.json; echo
curl -s --max-time 15 --resolve $HOST:$PORT:127.0.0.1 -w " вход в аккаунт через нас -> %{http_code} (ждём 200)\n" https://$HOST:$PORT/api/v1/health
curl -s --max-time 15 --resolve $HOST:$PORT:127.0.0.1 -o /dev/null -w "чужой адрес аккаунта -> %{http_code} (ждём 404)\n" https://$HOST:$PORT/api/v1/admin/stats
echo "HSTS на этом имени (должно быть пусто):"; for q in 443 8443 $PORT; do curl -skI --max-time 6 --resolve $HOST:$q:127.0.0.1 https://$HOST:$q/ | grep -i strict-transport; done
$D/bin/ffmpeg -version | head -1
curl -s -o /dev/null --max-time 10 -w "скорость загрузки %{speed_download} байт/с\n" "https://speed.cloudflare.com/__down?bytes=50000000"
head -c 25000000 /dev/zero | curl -s -o /dev/null --max-time 10 -w "скорость отдачи %{speed_upload} байт/с\n" -X POST --data-binary @- https://speed.cloudflare.com/__up
echo "== чужое не изменилось"; snap > $B/services-after.txt; diff $B/services-before.txt $B/services-after.txt && echo "все службы и контейнеры как были"
echo "firewall: $(ufw status 2>/dev/null | head -1)"; journalctl -u yai-msx -n 5 --no-pager -o cat; free -m | sed -n 2p; df -h / | tail -1; du -sh $D
echo ГОТОВО
