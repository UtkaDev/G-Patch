#!/system/bin/sh
D=/data/adb/utka-pixel-audio
B=/data/adb/post-fs-data.d/utka-pixel-audio.sh
W=/data/adb/service.d/utka-pixel-audio.sh
G=utka_pixel_sounds
cd "$D" || exit 1
# Android Binder rejects a regular root-private lock file as standard input.
settings(){ /system/bin/settings "$@" </dev/null; }
content(){ /system/bin/content "$@" </dev/null; }
targets=map
[ ! -s resolved ] || targets=resolved
resolve_map(){
 # Windows checkouts can append CR to every target filename.
 tr -d '\r' < map > map.lf || return 1
 : > resolved.new || return 1
 while read file target;do
   if [ -f "$target" ];then
     echo "$file $target" >> resolved.new
   else
     name=$(basename "$target")
     for base in product my_stock system system_ext my_product;do
       alt="/$base/media/audio/ui/$name"
       if [ -f "$alt" ];then echo "$file $alt" >> resolved.new;break;fi
     done
   fi
 done < map.lf
 rm -f map.lf
 [ -s resolved.new ] && sort -u resolved.new > resolved && rm -f resolved.new
}
bind_ui(){
 while read file target; do
  [ -f "$target" ] || continue
  grep -Fq " $target " /proc/self/mountinfo && continue
  mount -o bind "$D/ui/$file.ogg" "$target" || return 1
 done < "$targets"
}
media(){
 for pair in Ringtones:ringtones Notifications:notifications Alarms:alarms;do
  dir=/storage/emulated/0/${pair%:*}/Google\ Pixel
  src=${pair#*:}
  if [ "$1" = on ];then
   if [ -e "$dir" ] && [ ! -f "$dir/.utka_pixel" ];then return 1;fi
   mkdir -p "$dir" && touch "$dir/.utka_pixel" || return 1
  else
   [ -f "$dir/.utka_pixel" ] || continue
  fi
  n=0
  for f in "$src"/*.ogg;do
   dest="$dir/${f##*/}"
   if [ "$1" = on ];then
    if [ -e "$dest" ];then
     cmp -s "$f" "$dest" || return 1
    else
     cp "$f" "$dir/.utka-part" && mv "$dir/.utka-part" "$dest" || return 1
    fi
   elif cmp -s "$f" "$dest";then rm -f "$dest";else continue;fi
   content call --uri content://media --method scan_file --arg "$dest" >/dev/null &
   n=$((n+1))
   if [ $((n%4)) = 0 ];then wait;fi
  done
  wait
  if [ "$1" = off ];then rm -f "$dir/.utka_pixel";rmdir "$dir" 2>/dev/null;fi
 done
 return 0
}
# The intent and the transaction are different. A reboot during "on" must
# resume the import, never erase the user's selected tones.
blocked(){
 case "$(getprop debug.utkagpatch.block)" in all|*a*) return 0;;esac
 return 1
}
restore_flag(){
 if [ -f active ] && ! blocked;then
  [ "$(settings get global "$G")" = 1 ] || settings put global "$G" 1
 fi
}
begin(){
 printf '%s\n' "$1" > pending.new && mv pending.new pending
}
case "$1" in
 boot)
  [ -f active ] || exit 0
  blocked && exit 0
  bind_ui || begin on
  exit 0;;
 watch)
  until [ "$(getprop sys.boot_completed)" = 1 ];do sleep 4;done
  restore_flag
  until [ "$(getprop sys.user.0.ce_available)" = true ] || [ -d /storage/emulated/0/Android ];do sleep 6;done
  /system/bin/sh "$D/control.sh" recover
  exit $?;;
 status)
  if [ -f active ] && ! blocked;then restore_flag;exit 0;fi
  exit 1;;
 recover)
  if blocked || [ "$(cat pending 2>/dev/null)" = off ];then
   if [ -f active ] || [ -f pending ];then exec /system/bin/sh "$D/control.sh" off;fi
  elif [ -f active ];then
   restore_flag
   if [ -f pending ];then exec /system/bin/sh "$D/control.sh" on;fi
  elif [ -f pending ];then exec /system/bin/sh "$D/control.sh" off;fi
  exit 0;;
esac
touch operation.lock || exit 1
exec <operation.lock
flock -n 0 || exit 2
case "$1" in
 on)
  blocked && exit 1
  if [ -f active ] && [ ! -f pending ];then restore_flag;exit $?;fi
  resolve_map || exit 1
  targets=resolved
  mkdir -p /data/adb/service.d /data/adb/post-fs-data.d || exit 1
  if [ ! -f active ];then
   for k in ringtone ringtone_sim2 notification_sound notification_sound_sim2 notification_sound_sms notification_sound_calendar alarm_alert;do
    value=$(settings get system "$k") || exit 1
    echo "$k $value"
   done > defaults.new
   mv defaults.new defaults || exit 1
  fi
  begin on || exit 1
  trap 'if [ -f pending ];then flock -u 0; /system/bin/sh "$D/control.sh" off;fi' EXIT
  chmod 644 ui/*.ogg && chcon u:object_r:system_file:s0 ui/*.ogg || exit 1
  echo "#!/system/bin/sh
/system/bin/sh $D/control.sh boot" > "$B.new"
  echo "#!/system/bin/sh
/system/bin/sh $D/control.sh watch </dev/null >/dev/null 2>&1 &" > "$W.new"
  chmod 755 "$B.new" "$W.new" && mv "$B.new" "$B" && mv "$W.new" "$W" || exit 1
  bind_ui || exit 1
  echo $$ > active
  restore_flag || exit 1
  media on || exit 1
  if [ "$(settings get global charging_started_sound)" = /product/media/audio/ui/ChargingStarted.ogg ] && [ ! -e /product/media/audio/ui/ChargingStarted.ogg ];then
   touch charge_changed
   settings put global charging_started_sound /product/media/audio/ui/charging.ogg
  fi
  rm -f pending
  trap - EXIT;;
 off)
  begin off || exit 1
  settings delete global "$G" >/dev/null || exit 1
  if [ -f charge_changed ] && [ "$(settings get global charging_started_sound)" = /product/media/audio/ui/charging.ogg ];then
   settings put global charging_started_sound /product/media/audio/ui/ChargingStarted.ogg
  fi
  rm -f charge_changed active "$B"
  while read file target;do
   if grep -F " $target " /proc/self/mountinfo |grep -q 'utka-pixel-audio/ui/';then umount -l "$target";fi
  done < "$targets"
  keep_media=0
  while read k val;do
   uri=$(settings get system "$k") || keep_media=1
   case "$uri" in content://media/external*/audio/media/*|content://0@media/external*/audio/media/*)
    row=$(content query --uri "${uri%%\?*}" --projection relative_path) || keep_media=1
    if echo "$row" | grep -q '/Google Pixel/';then
     if [ "$val" = null ];then settings delete system "$k";else settings put system "$k" "$val";fi
     [ "$(settings get system "$k")" = "$val" ] || keep_media=1
    fi;;
   esac
  done < defaults
  # Preserve indexed files if the OEM rejects restoring a selected URI.
  [ "$keep_media" = 0 ] || exit 1
  media off && rm -f pending "$W";;
 *) exit 2;;
esac
