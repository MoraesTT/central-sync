#!/usr/bin/env bash
# Teste de ponta a ponta no emulador. Uso: teste-emulador.sh <saída> <apk da Central> <apk falso> alarmes|freio|pagina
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
# Com um relógio correndo no aviso, o uiautomator nunca acha a tela parada e não lê nada: aí confere pelo sistema e aciona o botão direto.
avisa(){ adb shell dumpsys notification --noredact | grep -qF "$1"; }
aciona(){ adb shell "am broadcast --receiver-foreground -n $P/.AcaoReceiver -a $1: --es acao $1 --es id x" >/dev/null; sleep 2; }
hora(){ adb shell "su 0 date $1" >/dev/null; }

adb root; adb wait-for-device; sleep 3
adb shell settings put global hide_error_dialogs 1 # antes de tudo: no emulador lento, "Pixel Launcher isn't responding" cobre a página inteira
adb shell settings put global auto_time 0; adb shell settings put system screen_off_timeout 600000
adb shell cmd alarm set-timezone America/Sao_Paulo
if [ "$PARTE" = alarmes ]; then # Se o fuso ainda não pegou, a hora sai errada e os alarmes seguintes são marcados para outro dia.
  for _ in 1 2 3 4 5; do hora 010406002027.00; sleep 2; [ "$(adb shell date +%H%z | tr -d '\r')" = 06-0300 ] && break; done; adb shell date
fi
adb install -r "$2"; adb install -r "$3"
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
[ "$PARTE" = pagina ] || for c in READ WRITE; do adb shell pm grant $P android.permission.${c}_CALENDAR; done
adb shell appops set $P GET_USAGE_STATS allow; adb shell appops set $P SYSTEM_ALERT_WINDOW allow; adb shell dumpsys deviceidle whitelist +$P >/dev/null
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null; adb shell settings put system notification_cooldown_enabled 0; adb logcat -c
adb shell am start -W -n $P/.MainActivity >/dev/null
verifica "a página abre e fala com o celular" tem "Central pronta" 40; foto 1-pagina
if [ "$PARTE" = alarmes ]; then

echo "--- alarme com missão: sem botões no aviso e sem permissão de abrir por cima"
adb shell appops set $P SYSTEM_ALERT_WINDOW deny
adb shell input keyevent 3; hora 010406092027.50; sleep 1; adb shell input keyevent 223; sleep 5
verifica "a tela do alarme com missão vem junto com o som, não 10 s depois" espera_frente AlarmeActivity 9; foto 3-missao
adb logcat -d -s Central:I | grep "tela do alarme em" | tail -1
verifica "em menos de 3 s" bash -c "adb logcat -d -s Central:I | grep -oP 'tela do alarme em \K[0-9]+' | tail -1 | awk '{t=\$1} END{exit !(t>0 && t<3000)}'"
toca "Parar"; sleep 1; adb shell appops set $P SYSTEM_ALERT_WINDOW allow; adb shell input keyevent 224; adb shell wm dismiss-keyguard; sleep 1

echo "--- alarme com a tela apagada"
adb shell input keyevent 3; hora 010406292027.50; sleep 2; adb shell input keyevent 223
sleep 14
verifica "alarme acende a tela e abre sozinho" espera_frente AlarmeActivity 10
verifica "o som começa baixo e chega ao volume cheio" bash -c "for _ in 1 2 3 4 5 6; do adb logcat -d -s Central:I | grep -qE 'volume cheio depois de (8|9)[0-9]{3} ms' && exit 0; sleep 2; done; exit 1"
verifica "alarme toca som" bash -c "adb logcat -d -s Central:I | grep -qF 'alarme tocando som=true (escolhido)'"; foto 4-alarme
verifica "sem resposta da página, entra a tela simples" tem "Adiar 10 min" 10; foto 4c-simples; toca "Adiar 10 min"; sleep 2
verifica "soneca desliga o som" bash -c "! adb shell dumpsys activity services $P | grep -q AlarmeService"
adb shell input keyevent 224; adb shell wm dismiss-keyguard; sleep 1
hora 010406412027.30; sleep 4
verifica "soneca toca de novo" bash -c "adb shell dumpsys activity services $P | grep -q AlarmeService"
verifica "com o celular em uso, a tela do alarme abre sozinha" espera_frente AlarmeActivity 5; foto 4b-alarme-em-uso; tem "Parar" 10; toca "Parar"

echo "--- aviso com Feito"
# Um evento com #cobrar, como o que o Claude cria. O app lê a agenda a cada aviso que dispara.
adb shell "content insert --uri 'content://com.android.calendar/calendars?caller_is_syncadapter=true&account_name=t&account_type=LOCAL' --bind account_name:s:t --bind account_type:s:LOCAL --bind name:s:t --bind calendar_displayName:s:Teste --bind calendar_access_level:i:700 --bind ownerAccount:s:t --bind visible:i:1 --bind sync_events:i:1 --bind calendar_color:i:255"
CAL=$(adb shell content query --uri content://com.android.calendar/calendars --projection _id | grep -oP '_id=\K[0-9]+' | tail -1); INI=$(date -d '2027-01-04T10:30:00-03:00' +%s)000
adb shell "content insert --uri content://com.android.calendar/events --bind calendar_id:i:$CAL --bind title:s:Protocolar --bind description:s:'#cobrar' --bind dtstart:l:$INI --bind dtend:l:$((INI+1800000)) --bind eventTimezone:s:America/Sao_Paulo --bind organizer:s:t"
adb shell am force-stop com.google.android.apps.nexuslauncher; adb shell input keyevent 3; hora 010407592027.55; sleep 12
verifica "aviso chega com o app fechado" bash -c "adb shell dumpsys notification --noredact | grep -q 'Bloco de foco'"
hora 010408202027.05; sleep 6
verifica "cobra de novo depois de 20 min" bash -c "adb shell dumpsys notification --noredact | grep -q 'Ainda falta: Bloco de foco'"
adb shell cmd statusbar expand-notifications; sleep 2; foto 5-aviso
toca Feito; foto 5b-tocou; adb shell cmd statusbar collapse
adb shell am start -n $P/.MainActivity >/dev/null
verifica "Feito na notificação marca a meta" bash -c "adb shell 'grep -h feito:2027-01-04:foco /data/data/$P/shared_prefs/*.xml'"; # a página o uiautomator às vezes lê atrasada: a imagem mostra foto 6-feito; tela | grep -oP 'text="\K[^"]+' | head -30

echo "--- cobranças"
aviso_de(){ adb shell "am broadcast --receiver-foreground -n $P/.AcaoReceiver -a $1:$2 --es acao $1 --es id $2" >/dev/null; sleep 2; }
adb shell input keyevent 3; hora 010408592027.55; sleep 12; verifica "a cobrança chega" avisa "Foi no treino?"
adb shell cmd statusbar expand-notifications; sleep 2; foto 6b-cobranca; tela > "$OUT/u.xml"; grep -qF 'text="Fui"' "$OUT/u.xml" && grep -qF "Hoje não" "$OUT/u.xml" && ok "com os botões à vista" || ruim "com os botões à vista"; adb shell cmd statusbar collapse
hora 010409102027.05; sleep 6; verifica "e insiste no ritmo dela" avisa "Marca aí."
aviso_de hoje-nao treino@1; verifica "Hoje não tira o aviso" nao avisa "Foi no treino?"
hora 010409202027.10; sleep 6; verifica "e ele não volta no dia" nao avisa "Foi no treino?"
hora 010410292027.55; sleep 12; verifica "evento com #cobrar na agenda vira cobrança" avisa "Protocolar"; foto 6c-agenda
adb shell dumpsys alarm | grep -m3 "item:ag-"; adb logcat -d -s Central:W | tail -12; adb shell content query --uri content://com.android.calendar/events --projection _id:title:dtstart:organizer:ownerAccount:rrule:original_id:eventStatus:calendar_displayName:deleted:description
N=$(adb shell dumpsys notification --noredact | grep -oP 'ag-\d+' | head -1); aviso_de feito "$N"; verifica "Feito tira o aviso" nao avisa "Ainda falta: Protocolar"
adb shell content query --uri content://com.android.calendar/events --projection title:description | grep -A2 Protocolar | grep -q '\[feito 2027-01-04 10:30\]' && ok "e fica escrito na agenda" || ruim "e fica escrito na agenda"

elif [ "$PARTE" = pagina ]; then
echo "--- página, documentos e agenda"
toca Gravar; verifica "grava um documento" tem "Gravações: 1" 5
adb shell am force-stop $P; adb shell am start -W -n $P/.MainActivity >/dev/null
verifica "o documento continua depois de fechar" tem "Gravações: 1" 25
verifica "sem permissão, a agenda diz que não está ligada" tem "Agenda: erro server_not_connected" 3
for c in READ WRITE; do adb shell pm grant $P android.permission.${c}_CALENDAR; done
adb shell "content insert --uri 'content://com.android.calendar/calendars?caller_is_syncadapter=true&account_name=t&account_type=LOCAL' --bind account_name:s:t --bind account_type:s:LOCAL --bind name:s:t --bind calendar_displayName:s:Teste --bind calendar_access_level:i:700 --bind ownerAccount:s:t --bind visible:i:1 --bind sync_events:i:1 --bind calendar_color:i:255"
adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 2
toca "Marcar na agenda"; verifica "marca e lê a agenda do celular" tem "Dentista de teste" 8; verifica "dia inteiro entra e volta nos mesmos dias" tem "Viagem de teste $(date -u -d "+1 day" +%F) a $(date -u -d "+3 day" +%F)" 2; foto 20-agenda
adb shell content query --uri content://com.android.calendar/reminders | grep -q 'minutes=60' && ok "o aviso vai junto" || ruim "o aviso vai junto"
verifica "a lista de eventos desceu da internet" adb shell ls /data/data/$P/files/eventos.json
toca "Mandar registro"; verifica "sem a agenda separada, o registro não vai" tem "Registro: false IllegalStateException" 5
adb shell "content insert --uri 'content://com.android.calendar/calendars?caller_is_syncadapter=true&account_name=t&account_type=LOCAL' --bind account_name:s:t --bind account_type:s:LOCAL --bind name:s:d --bind calendar_displayName:s:'Dados do app' --bind calendar_access_level:i:700 --bind ownerAccount:s:t --bind visible:i:1 --bind sync_events:i:1 --bind calendar_color:i:255"
toca "Mandar registro"; verifica "com a agenda separada, o registro vai" tem "Registro: true true true" 5
verifica "e não aparece entre os compromissos" bash -c "! adb exec-out cat /sdcard/u.xml | grep -q 'Agenda: [^.]*Dados do app'"
R=$(adb shell content query --uri content://com.android.calendar/events --projection title:description:allDay | grep "Dados do app"); echo "$R"
[ "$(echo "$R" | wc -l)" = 1 ] && echo "$R" | grep -q "80,2 kg, allDay=1" && ok "um evento por dia, com o texto novo" || ruim "um evento por dia, com o texto novo"
adb shell pm grant $P android.permission.CAMERA; toca "Tocar alarme"; sleep 2; adb shell input keyevent 223
verifica "alarme de teste toca com a tela apagada" espera_frente AlarmeActivity 25; foto 21-alarme
verifica "a tela do alarme é a da página" tem "Página de exemplo" 6; verifica "a câmera abre na tela do alarme" tem "Câmera: ok" 12; foto 21b-camera
toca "Esperar 5 min"; sleep 2; verifica "a pausa entre missões cala o alarme" bash -c "! adb shell dumpsys activity services $P | grep -q AlarmeService"
adb shell input keyevent 224; adb shell wm dismiss-keyguard; sleep 1; adb shell cmd statusbar expand-notifications; verifica "e o aviso diz o que falta" avisa "Faltam 3 contas"; adb shell input tap 540 676; sleep 1
verifica "tocar no aviso faz agora" espera_frente AlarmeActivity 8; adb shell cmd statusbar collapse
toca "Desligar pela página"; sleep 2; verifica "a página desliga o alarme" bash -c "! adb shell dumpsys activity services $P | grep -q AlarmeService"
adb shell input keyevent 224; adb shell wm dismiss-keyguard; sleep 1
adb logcat -d > "$OUT/logcat.txt"; grep -E " Central *: " "$OUT/logcat.txt" | cut -c1-200 | tail -20
grep -A25 'FATAL EXCEPTION' "$OUT/logcat.txt" | grep -F "$P" && ruim "o app quebrou"
echo "falhas: $FALHAS"; exit $((FALHAS>0))

else
echo "--- freio"
abre_ig(){ adb shell am start -n $IG/.Falso >/dev/null; }
adb shell input keyevent 3; sleep 1; abre_ig
verifica "serviço do freio está de pé" bash -c "adb shell dumpsys activity services $P | grep -q FreioService"
verifica "fora do horário trancado, o Instagram abre direto" nao espera_frente BloqueioActivity 5
# Logo depois do botão de início, o Android às vezes volta para a tela inicial por cima do app.
abre_app(){ adb shell input keyevent 3; sleep 3; adb shell am start -W -n $P/.MainActivity >/dev/null; espera_frente MainActivity 10; sleep 2; }
# puxao = 1 min na config de teste
sleep 8; verifica "com o Instagram aberto, nenhum aviso conta o tempo" nao avisa " min hoje"; adb shell cmd statusbar expand-notifications; sleep 2; foto 7a-cortina; adb shell cmd statusbar collapse; sleep 1
verifica "o aviso fixo do Freio não conta nada" avisa "Freio ligado"
verifica "somou 1 min, sai do app" espera_frente ChegaActivity 70; sleep 2; foto 7a-chega
verifica "com a bronca" tem "Chega, né?" 5; verifica "e o que fazer no lugar" tem "Já deu por agora. Vai beber uma água." 1; verifica "e os minutos de cada app" tem "Instagram" 1
toca "Sair"; verifica "sair volta para a tela inicial" nao espera_frente "$IG\|$P" 2
abre_app; toca "Esconder aviso"; sleep 3; foto 7a-chave; b=$(tela | grep -oP 'class="android.widget.Switch"[^>]*?bounds="\K[^"]+' | head -1); read -r a c d e <<<"$(echo "$b" | tr -c '0-9\n' ' ')"; adb shell input tap $(((a+d)/2)) $(((c+e)/2)); sleep 2
verifica "a chave do celular apaga o aviso fixo" nao avisa "Freio ligado"; verifica "e o freio segue de pé" bash -c "adb shell dumpsys activity services $P | grep -q 'isForeground=true'"
abre_app; toca "Esconder aviso"; verifica "a página sabe que já sumiu" tem "Aviso escondido" 4; adb shell cmd statusbar expand-notifications; sleep 2; foto 7a-sem-aviso; adb shell cmd statusbar collapse; adb shell input keyevent 3; sleep 2
abre_ig; verifica "abrir de novo começa outra contagem, não expulsa na hora" nao espera_frente ChegaActivity 5; adb shell input keyevent 3; sleep 2
abre_app; toca "Estudar"; sleep 2; verifica "o bloco de estudo vira uma barra" bash -c "adb shell dumpsys notification --noredact | grep -q 'Estudo 1 hora'"
adb shell cmd statusbar expand-notifications; sleep 2; foto 7a-estudo; aciona tempo-fim; verifica "terminar começa o descanso" avisa "Descanso de 15 min"; foto 7a-descanso; aciona tempo-parar; verifica "chega por agora tira a barra" nao avisa "Descanso de 15 min"; adb shell cmd statusbar collapse; sleep 1
abre_app; toca "Trancar agora"; sleep 2; abre_ig
verifica "trancado, o Instagram é coberto" espera_frente BloqueioActivity 12; sleep 2; foto 7-bloqueio
verifica "o bloqueio diz o motivo" tem "Você trancou." 5; verifica "e a hora em que abre" tem "Abre" 1
verifica "e o nome do app" tem "Instagram" 1
toca "Sair"; sleep 1
verifica "do bloqueio também volta para a tela inicial" nao espera_frente "$IG\|$P" 1
abre_ig; verifica "abrir de novo bloqueia de novo" espera_frente BloqueioActivity 12
abre_app; toca "Relatório"; verifica "o relatório conta o bloqueio" tem "bloqueou $IG" 5; foto 7b-relatorio
toca "Destrancar"; sleep 1

echo "--- barreira"
adb shell settings put secure enabled_accessibility_services $P/$P.BarreiraService; adb shell settings put secure accessibility_enabled 1; sleep 4
abre_ig; sleep 3
verifica "a faixa pequena do feed não é barrada" espera_frente Falso 2
adb shell am start -n $IG/.Reels >/dev/null; sleep 4
verifica "o Reels em tela cheia é barrado" bash -c "adb logcat -d -s Central:I | grep -q 'barrado com.instagram.android'"
verifica "e volta para o feed" espera_frente Falso 3
adb shell settings put secure accessibility_enabled 0; adb shell settings delete secure enabled_accessibility_services >/dev/null
adb shell am start -n $P/.MainActivity >/dev/null; sleep 3; foto 8-depois
fi

echo "--- log antes de reiniciar"; adb logcat -d > "$OUT/logcat1.txt"
grep -E " Central *: |FATAL|Background activity|BAL|ActivityTaskManager: START|force-stop|Force stopping|am_kill|Killing .*br.central" "$OUT/logcat1.txt" | grep -v "VM exiting\|START com.android.internal" | cut -c1-250 | tail -40
sort "$OUT/dump.txt" | uniq -c
adb shell dumpsys usagestats | grep -E "ACTIVITY_RESUMED" | tail -12
echo "--- reinício"
adb reboot; adb wait-for-device; until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done; sleep 25
adb root >/dev/null; sleep 3
# O Android avisa os apps que ligou depois de sys.boot_completed; na máquina lenta isso passa dos 28 s.
voltaram(){ for n in $(seq 30); do adb shell dumpsys alarm | grep -q 'item:acordar' && { echo "alarmes de volta na leitura $n"; return 0; }; sleep 2; done; return 1; }
verifica "alarmes voltam depois de reiniciar" voltaram; adb logcat -d -b events -v time | grep "am_proc_start.*$P," | head -3; adb shell date
verifica "freio volta depois de reiniciar" bash -c "adb shell dumpsys activity services $P | grep -q FreioService"
adb logcat -d > "$OUT/logcat.txt"
grep -h -A25 'FATAL EXCEPTION' "$OUT"/logcat*.txt | grep -F "$P" && ruim "o app quebrou"
echo "falhas: $FALHAS"; exit $((FALHAS>0))
