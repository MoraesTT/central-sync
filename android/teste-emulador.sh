#!/usr/bin/env bash
# Teste de ponta a ponta no emulador. Uso: teste-emulador.sh <saída> <apk da Central> <apk falso> alarmes|freio|gastos|estudo
set -u
PARTE=$4; OUT=${1:-saida}; mkdir -p "$OUT"; FALHAS=0; P=br.central.app; IG=com.instagram.android
ok(){ echo "OK    $1" | tee -a "$OUT/resultado.txt"; }
ruim(){ echo "FALHA $1" | tee -a "$OUT/resultado.txt"; FALHAS=$((FALHAS+1)); foto "falha-$FALHAS"; }
foto(){ adb exec-out screencap -p > "$OUT/$1.png"; }
tela(){ adb shell "rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml" >>"$OUT/dump.txt" 2>&1; adb exec-out cat /sdcard/u.xml 2>/dev/null; }
tem(){ for _ in $(seq "${2:-8}"); do tela | grep -qF "$1" && return 0; sleep 1; done; return 1; }
toca(){ local b; for _ in 1 2 3 4 5; do b=$(tela | grep -oP "(text|content-desc)=\"$1\"[^>]*?bounds=\"\K[^\"]+" | head -1); [ -n "$b" ] && break; sleep 1; done
  [ -z "$b" ] && { ruim "não achei o botão '$1'"; return 1; }; read -r a c d e <<<"$(echo "$b" | tr -c '0-9\n' ' ')"; adb shell input tap $(((a+d)/2)) $(((c+e)/2)); sleep 1; }
frente(){ adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'; }
espera_frente(){ for _ in $(seq "${2:-12}"); do frente | grep -q "$1" && return 0; sleep 1; done; return 1; }
verifica(){ if "${@:2}"; then ok "$1"; else ruim "$1"; fi; }
nao(){ ! "$@"; }
hora(){ adb shell "su 0 date $1" >/dev/null; }

adb root; adb wait-for-device; sleep 3
adb shell settings put global auto_time 0; adb shell settings put system screen_off_timeout 600000
adb shell "su 0 setprop persist.sys.timezone America/Sao_Paulo"; if [ "$PARTE" = alarmes ]; then hora 010406002027.00; fi
if [ "$PARTE" = gastos ]; then hora @1802264400; node prova-gastos/gera.mjs srv 2027-02-10; python3 -m http.server 8099 --directory srv </dev/null >/dev/null 2>&1 & trap "kill $!" EXIT; fi
adb install -r "$2"; adb install -r "$3"
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb shell appops set $P GET_USAGE_STATS allow; adb shell appops set $P SYSTEM_ALERT_WINDOW allow; adb shell dumpsys deviceidle whitelist +$P >/dev/null
adb logcat -c
adb shell am start -W -n $P/.MainActivity >/dev/null
verifica "abre na tela Hoje" tem "Metas do dia" 25; foto 1-hoje
if [ "$PARTE" = alarmes ]; then
for a in Estudo Freio Alarmes Ajustes; do toca $a && foto "2-$a"; done
toca Alarmes; toca Novo; sleep 2; foto 3-novo-alarme; adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 1; toca Hoje

echo "--- alarme com a tela apagada"
adb shell input keyevent 3; hora 010406292027.50; sleep 2; adb shell input keyevent 223
sleep 14
verifica "alarme acende a tela e abre sozinho" espera_frente AlarmeActivity 10
verifica "alarme toca som" bash -c "adb logcat -d -s Central:I | tee /dev/stderr | grep -q 'alarme tocando som=true'"; foto 4-alarme
toca "Adiar 10 min"; sleep 2
verifica "soneca desliga o som" bash -c "! adb shell dumpsys activity services $P | grep -q AlarmeService"
adb shell input keyevent 224; adb shell wm dismiss-keyguard; sleep 1
hora 010406412027.30; sleep 4
# Com o celular em uso, o Android mostra o alarme como faixa no topo, não em tela cheia.
verifica "soneca toca de novo" bash -c "adb shell dumpsys activity services $P | grep -q AlarmeService"
adb shell cmd statusbar expand-notifications; sleep 2; foto 4b-alarme-em-uso; toca "Parar"; adb shell cmd statusbar collapse

echo "--- aviso com Feito"
adb shell am force-stop com.google.android.apps.nexuslauncher; adb shell input keyevent 3; hora 010407592027.55; sleep 12
verifica "aviso chega com o app fechado" bash -c "adb shell dumpsys notification --noredact | grep -q 'Bloco de foco'"
hora 010408202027.05; sleep 6
verifica "cobra de novo depois de 20 min" bash -c "adb shell dumpsys notification --noredact | grep -q 'Ainda falta: Bloco de foco'"
adb shell cmd statusbar expand-notifications; sleep 2; foto 5-aviso
toca Feito; foto 5b-tocou; adb shell cmd statusbar collapse
adb shell am start -n $P/.MainActivity >/dev/null
verifica "Feito na notificação marca a meta" tem "feito às" 8; foto 6-hoje-feito

elif [ "$PARTE" = gastos ]; then
echo "--- ligar os gastos"
aviso(){ for _ in $(seq 20); do adb shell dumpsys notification --noredact | grep -qF "$1" && return 0; sleep 1; done; return 1; }
adb push srv/central-celular.json /sdcard/Download/central-celular.json
toca Ajustes; adb shell input swipe 540 1800 540 500 300; sleep 1
toca "Código"; adb shell input text ABCDEFGHJKMNPQRT; adb shell input keyevent 4; sleep 1; foto 9-codigo
escolhe(){ toca "Escolher o arquivo"; sleep 3; foto "$1"; toca central-celular.json; }
escolhe 10-arquivo
verifica "código errado é recusado" tem "O código não confere" 15
toca "ABCDEFGHJKMNPQRT"; adb shell input keyevent 123; adb shell input keyevent 67; adb shell input text S; adb shell input keyevent 4; sleep 1
escolhe 10b-arquivo
verifica "código certo liga os gastos" tem "Ligado. Os gastos chegam sozinhos" 20; foto 11-ligado
[ $FALHAS -gt 0 ] && { adb logcat -d | grep " Central *: "; echo "falhas: $FALHAS"; exit 1; }
verifica "arquivo de ligação é apagado" bash -c "! adb shell ls /sdcard/Download/ | grep -q central-celular"
toca Hoje
verifica "busca baixada, decifrada e calculada" tem "Mercado Açaí" 25; verifica "conta certa" tem "R$ 120" 3; foto 12-gastos
verifica "avisa a faixa do limite" aviso "80% do limite de fevereiro"
echo "--- compra nova com o app fechado"
adb shell input keyevent 3; sleep 2; adb shell am kill $P; adb shell dumpsys jobscheduler $P | grep -m3 GastosJob
node prova-gastos/gera.mjs srv 2027-02-10 300
adb shell cmd jobscheduler run -f $P 71
verifica "aviso de limite chega com o app fechado" aviso "Passou do limite de fevereiro"
adb shell cmd statusbar expand-notifications; sleep 2; foto 13-aviso; adb shell cmd statusbar collapse
adb shell am start -W -n $P/.MainActivity >/dev/null
verifica "a compra nova aparece" tem "Compra Nova" 15; foto 14-estourado
adb logcat -d > "$OUT/logcat.txt"; grep -E " Central *: |FATAL" "$OUT/logcat.txt" | cut -c1-250 | tail -30
verifica "nada pessoal no log" bash -c "! grep -E 'Mercado A|Compra Nova|PRIVATE KEY' '$OUT/logcat.txt'"
grep -A25 'FATAL EXCEPTION' "$OUT/logcat.txt" | grep -F "$P" && ruim "o app quebrou"
echo "falhas: $FALHAS"; exit $((FALHAS>0))

elif [ "$PARTE" = estudo ]; then
echo "--- estudo"
abre_ig(){ adb shell am start -n $IG/.Falso >/dev/null; }
pula(){ adb shell "su 0 date @$(( $(adb shell date +%s | tr -d "\r") + $1 ))" >/dev/null; }
toca Estudo; verifica "sugere a matéria que mais vale" tem "Vale 10 questões na prova"; foto 20-estudo
toca "25 min"; toca "Começar"; sleep 2; foto 21-bloco
abre_ig; verifica "estudando, o Instagram fica trancado" espera_frente PausaActivity 12; sleep 7; foto 22-trancado
verifica "sem botão de abrir" bash -c "! adb shell 'uiautomator dump /sdcard/u.xml >/dev/null; cat /sdcard/u.xml' | grep -q 'Abrir por'"
toca Sair
adb shell am start -n $P/.MainActivity >/dev/null; sleep 1; toca Freio
verifica "regras do freio também trancam" tem "As regras também estão trancadas" 5; foto 23-freio-trancado
adb shell input keyevent 3; pula 1510; sleep 6
verifica "avisa o fim do bloco" bash -c "adb shell dumpsys notification --noredact | grep -q 'Bloco de 25 min feito'"
adb shell am start -n $P/.MainActivity >/dev/null; sleep 1; toca Hoje; toca "Registrar o bloco"
toca "Questões"; adb shell input text 20; toca "Acertos"; adb shell input text 11; toca "O que você errou"; adb shell input text regra; adb shell input keyevent 4; sleep 1; foto 24-registro
toca Salvar; sleep 1; verifica "nota da matéria aparece" tem "25 min de 14 h" 5; foto 25-depois
adb shell input swipe 540 1700 540 500 300; sleep 1; foto 26-prova
verifica "acerto calculado" tem "55%" 4
toca Hoje; verifica "a meta marca sozinha" tem "feito às" 5; foto 27-hoje
abre_ig; verifica "depois do bloco volta a pausa normal" espera_frente PausaActivity 12; sleep 7; verifica "com botão de abrir" tem "Abrir por 5 min" 4
adb logcat -d > "$OUT/logcat.txt"; grep -A25 'FATAL EXCEPTION' "$OUT/logcat.txt" | grep -A12 -F "$P" && ruim "o app quebrou"
echo "falhas: $FALHAS"; exit $((FALHAS>0))

else
echo "--- freio"
abre_ig(){ adb shell am start -n $IG/.Falso >/dev/null; }
adb shell input keyevent 3; sleep 1; abre_ig
verifica "serviço do freio está de pé" bash -c "adb shell dumpsys activity services $P | grep -q FreioService"
verifica "abrir o Instagram mostra a pausa" espera_frente PausaActivity 12; foto 7-pausa
toca Sair; sleep 1
verifica "Sair volta para a tela inicial" nao espera_frente "$IG\|$P" 1
abre_ig; espera_frente PausaActivity 12; sleep 6
toca "Abrir por 5 min"; sleep 5
verifica "depois da espera, abre e deixa usar" espera_frente $IG 3
# Salto curto: com salto de meses o Android do emulador para de registrar o uso dos apps.
adb shell "su 0 date @$(( $(adb shell date +%s | tr -d "\r") + 330 ))" >/dev/null
verifica "acabou o tempo, a pausa volta" espera_frente PausaActivity 12
sleep 6; toca "Abrir por 5 min"

echo "--- barreira"
adb shell settings put secure enabled_accessibility_services $P/$P.BarreiraService; adb shell settings put secure accessibility_enabled 1; sleep 4
abre_ig; sleep 3
verifica "a faixa pequena do feed não é barrada" espera_frente Falso 2
adb shell am start -n $IG/.Reels >/dev/null; sleep 4
verifica "o Reels em tela cheia é barrado" bash -c "adb logcat -d -s Central:I | grep -q 'barrado com.instagram.android'"
verifica "e volta para o feed" espera_frente Falso 3
adb shell settings put secure accessibility_enabled 0; adb shell settings delete secure enabled_accessibility_services >/dev/null
adb shell am start -n $P/.MainActivity >/dev/null; sleep 3; toca Freio; foto 8-freio-uso
fi

echo "--- log antes de reiniciar"; adb logcat -d > "$OUT/logcat1.txt"
grep -E " Central *: |FATAL|Background activity|BAL|ActivityTaskManager: START|force-stop|Force stopping|am_kill|Killing .*br.central" "$OUT/logcat1.txt" | grep -v "VM exiting\|START com.android.internal" | cut -c1-250 | tail -40
sort "$OUT/dump.txt" | uniq -c
adb shell dumpsys usagestats | grep -E "ACTIVITY_RESUMED" | tail -12
echo "--- reinício"
adb reboot; adb wait-for-device; until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done; sleep 25
adb root >/dev/null; sleep 3
verifica "alarmes voltam depois de reiniciar" bash -c "adb shell dumpsys alarm | grep -q 'item:acordar'"
verifica "freio volta depois de reiniciar" bash -c "adb shell dumpsys activity services $P | grep -q FreioService"
adb logcat -d > "$OUT/logcat.txt"
grep -h -A25 'FATAL EXCEPTION' "$OUT"/logcat*.txt | grep -F "$P" && ruim "o app quebrou"
echo "falhas: $FALHAS"; exit $((FALHAS>0))
