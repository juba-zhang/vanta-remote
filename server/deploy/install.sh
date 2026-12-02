#!/bin/sh
set -e

if [ ! -x /usr/bin/vanta-server ]; then
  mv /tmp/vanta-server /usr/bin/vanta-server
fi
chmod 755 /usr/bin/vanta-server
mkdir -p /etc/vanta

cat > /etc/init.d/vanta <<'INITEOF'
#!/bin/sh /etc/rc.common

START=95
STOP=10
USE_PROCD=1
PROG=/usr/bin/vanta-server

start_service() {
	config_load vanta
	local enabled api_port relay_port relay_tls relay_otp relay_list
	config_get_bool enabled main enabled 1
	[ "$enabled" = "1" ] || return 0
	config_get api_port main api_port 9100
	config_get relay_port main relay_port 9000
	config_get_bool relay_tls main relay_tls 1
	config_get_bool relay_otp main relay_otp 1
	config_get_bool relay_list main relay_list 0

	local flags=""
	[ "$relay_tls" = "1" ] && flags="$flags -relay-tls"
	# 必须显式传值：二进制里 -relay-otp 的默认值是 true，省略等于开启
	flags="$flags -relay-otp=$relay_otp"
	[ "$relay_list" = "1" ] && flags="$flags -relay-list"

	procd_open_instance vanta
	procd_set_param command $PROG -data /etc/vanta -api 0.0.0.0:$api_port -relay 0.0.0.0:$relay_port $flags
	procd_set_param respawn 3600 5 5
	procd_set_param stdout 1
	procd_set_param stderr 1
	procd_set_param limits nofile="4096 4096"
	procd_close_instance
}

service_triggers() {
	procd_add_reload_trigger vanta
}
INITEOF
chmod 755 /etc/init.d/vanta

if [ ! -f /etc/config/vanta ]; then
cat > /etc/config/vanta <<'CONFEOF'
config vanta 'main'
	option enabled '1'
	option api_port '9100'
	option relay_port '9000'
	option relay_tls '1'
	option relay_otp '0'
	option relay_list '0'
CONFEOF
fi

/etc/init.d/vanta enable
/etc/init.d/vanta start
sleep 5

echo "--- 进程 ---"
ps | grep vanta-server | grep -v grep || echo "未运行"
echo "--- 端口 ---"
netstat -lntp 2>/dev/null | grep -E ':9100|:9000' || echo "无监听"
echo "--- health ---"
wget -q -O - http://127.0.0.1:9100/api/health || echo "health 失败"
echo
echo "--- 数据目录 ---"
ls -l /etc/vanta/
echo "--- 日志 ---"
logread | grep -i vanta | tail -8
