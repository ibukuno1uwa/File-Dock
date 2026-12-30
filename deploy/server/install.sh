#!/bin/bash
# Puts a new version in place. If it does not start, the previous one comes back.
set -euo pipefail
new=/home/ubuntu/filedock-upload
app=/srv/filedock
[ -f "$new/app.jar" ] && [ -f "$new/web/index.html" ] || { echo "Nothing to install in $new"; exit 1; }

works() {
	for _ in $(seq 60); do
		# 401 is the right answer when nobody is logged in.
		[ "$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8080/auth/me)" = 401 ] && return 0
		sleep 1
	done
	return 1
}

[ -f "$app/app.jar" ] && cp "$app/app.jar" "$app/app.jar.old"
install -o root -g root -m 644 "$new/app.jar" "$app/app.jar"
systemctl restart filedock
if ! works; then
	echo "The new version did not start. Its last messages:"
	journalctl -u filedock -n 40 --no-pager
	if [ -f "$app/app.jar.old" ]; then
		mv "$app/app.jar.old" "$app/app.jar"
		systemctl restart filedock
		works && echo "The previous version is running again."
	fi
	exit 1
fi

rm -rf "$app/web.new"
cp -r "$new/web" "$app/web.new"
chown -R root:root "$app/web.new"
chmod -R a+rX,go-w "$app/web.new"
rm -rf "$app/web"
mv "$app/web.new" "$app/web"
rm -rf "$new"
echo "The new version is running."
