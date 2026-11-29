#!/system/bin/sh
echo "=== media_codecs xml files ==="
ls /vendor/etc/media_codecs*.xml /system/etc/media_codecs*.xml /vendor/etc/media_codecs_performance*.xml 2>/dev/null
echo "=== avc codec names ==="
for f in /vendor/etc/media_codecs*.xml /system/etc/media_codecs*.xml; do
    [ -f "$f" ] || continue
    grep -o 'name="[^"]*avc[^"]*"' "$f"
done 2>/dev/null | sort -u
echo "=== c2 / omx avc components ==="
dumpsys media.codec 2>/dev/null | grep -i avc | head -20
echo "=== stagefright list ==="
dumpsys media.player 2>/dev/null | grep -i -A2 avc | head -20
