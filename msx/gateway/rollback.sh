#!/bin/bash
# Полностью убирает MSX-шлюз. Чужого не касается.
systemctl disable --now yai-msx 2>&1 | tail -1
rm -f /etc/systemd/system/yai-msx.service; systemctl daemon-reload; rm -rf /opt/yai-msx
echo "yai-msx: $(systemctl is-active yai-msx)"; echo "yai-relay: $(systemctl is-active yai-relay)"; echo ГОТОВО
