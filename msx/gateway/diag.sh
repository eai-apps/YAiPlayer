# ТОЛЬКО ЧТЕНИЕ: журнал MSX-шлюза (адресов и паролей в нём нет)
echo "yai-msx: $(systemctl is-active yai-msx)"; uptime; free -m | sed -n 2p; df -h / | tail -1
journalctl -u yai-msx --since "-1 day" --no-pager -o short-iso | tail -400 | cut -c1-600
echo ГОТОВО
