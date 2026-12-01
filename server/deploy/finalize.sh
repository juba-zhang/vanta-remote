#!/bin/sh
echo "--- 重启测试 ---"
/etc/init.d/vanta restart
sleep 5
pid=$(pgrep -f vanta-server | head -1)
echo "pid=$pid"
netstat -lntp 2>/dev/null | grep -E ':9100|:9000'

echo "--- 清理测试账号 ---"
/etc/init.d/vanta stop
sleep 1
rm -f /etc/vanta/account.json
/etc/init.d/vanta start
sleep 4
wget -q -O - http://127.0.0.1:9100/api/health
echo

echo "--- 开机自启 ---"
ls -l /etc/rc.d/ | grep vanta

echo "--- 空间 ---"
df -h /overlay | tail -1
