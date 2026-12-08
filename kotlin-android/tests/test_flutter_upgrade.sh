#!/usr/bin/env bash
set -euo pipefail
# Runs ONLY on a fresh CI emulator: never use on a user's device.
pkg=com.epinal.reader.romanstest
old="$RUNNER_TEMP/epinal-flutter-test-v6.apk"
new="$RUNNER_TEMP/Epinal-Romans-Test.apk"
fixture="$(pwd)/test/fixtures/with_cover.epub"
test -s "$old" && test -s "$new" && test -s "$fixture"
adb wait-for-device
# Emulator adbd can briefly close while its boot-time transport settles.
for attempt in 1 2 3; do
  if adb root; then break; fi
  adb wait-for-device
  sleep 2
done
adb wait-for-device
[[ "$(adb shell id -u | tr -d '\r')" == "0" ]] || { echo 'Le test de mise à jour requiert un émulateur root isolé'; exit 1; }
adb install "$old"
adb shell am force-stop "$pkg"
data="/data/user/0/$pkg"
uid="$(adb shell stat -c '%u' "$data" | tr -d '\r')"
[[ "$uid" =~ ^[0-9]+$ ]] || exit 1
python3 - "$RUNNER_TEMP/flutter-prefs.xml" <<'PY'
import json,sys,xml.etree.ElementTree as ET
book={'id':'upgrade-fixture','title':'Livre conservé','author':'Auteur test','cfi':'epubcfi(/6/2!/4/2/1:0)','progress':0.35,'categories':['Roman']}
root=ET.Element('map')
for key,value in {'flutter.library.v2':json.dumps([book],ensure_ascii=False,separators=(',',':')),'flutter.highlights.upgrade-fixture':json.dumps([{'cfi':'epubcfi(/6/2!/4/2,/1:0,/1:3)','text':'abc','note':'Note conservée'}],ensure_ascii=False,separators=(',',':'))}.items():
 ET.SubElement(root,'string',{'name':key}).text=value
ET.ElementTree(root).write(sys.argv[1],encoding='utf-8',xml_declaration=True)
PY
adb push "$fixture" /data/local/tmp/epinal-fixture.epub >/dev/null
adb push "$RUNNER_TEMP/flutter-prefs.xml" /data/local/tmp/epinal-prefs.xml >/dev/null
adb shell "mkdir -p '$data/app_flutter/books' '$data/shared_prefs'; cp /data/local/tmp/epinal-fixture.epub '$data/app_flutter/books/upgrade-fixture.epub'; cp /data/local/tmp/epinal-prefs.xml '$data/shared_prefs/FlutterSharedPreferences.xml'; chown -R $uid:$uid '$data/app_flutter' '$data/shared_prefs'; chmod 700 '$data/app_flutter' '$data/app_flutter/books' '$data/shared_prefs'; chmod 600 '$data/app_flutter/books/upgrade-fixture.epub' '$data/shared_prefs/FlutterSharedPreferences.xml'"
old_file="$(adb shell sha256sum "$data/app_flutter/books/upgrade-fixture.epub" | awk '{print $1}')"
old_prefs="$(adb shell sha256sum "$data/shared_prefs/FlutterSharedPreferences.xml" | awk '{print $1}')"
# -r proves Android accepts this specific package/certificate/version as a true update.
adb install -r "$new"
adb shell am start -W -n "$pkg/com.epinal.reader.MainActivity"
adb shell uiautomator dump /sdcard/epinal-window.xml >/dev/null
adb exec-out cat /sdcard/epinal-window.xml > "$RUNNER_TEMP/epinal-window.xml"
python3 - "$RUNNER_TEMP/epinal-window.xml" <<'PY'
import sys,xml.etree.ElementTree as ET
root=ET.parse(sys.argv[1]).getroot()
texts='\n'.join(e.get('text','') for e in root.iter())
assert 'Préparer la migration Flutter' in texts, 'Le prototype ne détecte pas les données Flutter après mise à jour : '+texts
PY
# Exercise the real migration UI against the retained data.
python3 - <<'PY'
import re,subprocess,time,xml.etree.ElementTree as ET

def adb(*args): return subprocess.run(['adb',*args],check=True,stdout=subprocess.PIPE,stderr=subprocess.PIPE).stdout

def find(text,contains=False,seconds=35):
    deadline=time.monotonic()+seconds
    last=''
    while time.monotonic()<deadline:
        try:
            adb('shell','uiautomator','dump','/sdcard/epinal-ui.xml')
            root=ET.fromstring(adb('exec-out','cat','/sdcard/epinal-ui.xml'))
            last=' | '.join(x.get('text','') for x in root.iter())
            for node in root.iter():
                value=node.get('text','')
                matches=text.casefold() in value.casefold() if contains else text.casefold()==value.casefold()
                if matches:
                    bounds=re.fullmatch(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]',node.get('bounds',''))
                    if bounds: return tuple(map(int,bounds.groups()))
            # The library itself is scrollable, especially on small screens.
            if text in ('Ouvrir la copie Flutter · lecteur CFI', 'Livre conservé'):
                for node in root.iter():
                    if node.get('class')=='android.widget.ScrollView':
                        m=re.fullmatch(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]',node.get('bounds',''))
                        if m:
                            x1,y1,x2,y2=map(int,m.groups());height=y2-y1
                            if height>30: adb('shell','input','swipe',str((x1+x2)//2),str(y2-height//5),str((x1+x2)//2),str(y1+height//5),'300')
                            break
        except (subprocess.CalledProcessError,ET.ParseError): pass
        time.sleep(1)
    raise AssertionError(f'Bouton ou état absent : {text} ; écran : {last}')

def tap(text):
    x1,y1,x2,y2=find(text)
    adb('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2))

# First launch copies and imports the retained Flutter library without deleting it.
find('Livre conservé',seconds=120)
tap('Ouvrir la copie Flutter · lecteur CFI')
find('Lecteur CFI expérimental · ouvert',seconds=90)
tap('Notes')
find('Flutter · abc · Note conservée',seconds=30)
print('Copie Flutter préparée automatiquement ; lecteur et note accessibles après mise à jour.')
PY
[[ "$old_file" == "$(adb shell sha256sum "$data/app_flutter/books/upgrade-fixture.epub" | awk '{print $1}')" ]]
[[ "$old_prefs" == "$(adb shell sha256sum "$data/shared_prefs/FlutterSharedPreferences.xml" | awk '{print $1}')" ]]
echo 'Mise à jour Flutter v6 → Kotlin acceptée ; EPUB et préférences inchangés et détectés.'
