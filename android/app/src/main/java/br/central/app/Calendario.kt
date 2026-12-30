package br.central.app

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import android.provider.CalendarContract.Reminders
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** A agenda que já está no celular (todas as contas), no mesmo formato que a Central lê do Google. */
object Calendario {
    private val zona get() = ZoneId.systemDefault()
    fun pode(c: Context) = listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR).all { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun <T> Context.linhas(u: Uri, campos: Array<String>, onde: String? = null, args: Array<String>? = null, ordem: String? = null, f: (android.database.Cursor) -> T): List<T> =
        (contentResolver.query(u, campos, onde, args, ordem) ?: error("a agenda não respondeu")).use { q -> buildList { while (q.moveToNext()) add(f(q)) } }

    /** Agenda separada por onde o Claude lê o que a pessoa marcou. Nunca aparece como compromisso nem recebe um. */
    private const val REGISTRO = "Dados do app"
    private const val FORA = "${Calendars.CALENDAR_DISPLAY_NAME} IS NOT '$REGISTRO'"
    private fun registro(c: Context) = c.linhas(Calendars.CONTENT_URI, arrayOf(Calendars._ID), "${Calendars.CALENDAR_DISPLAY_NAME}=? AND ${Calendars.CALENDAR_ACCESS_LEVEL}>=${Calendars.CAL_ACCESS_CONTRIBUTOR}", arrayOf(REGISTRO)) { it.getLong(0) }.firstOrNull()
    fun temRegistro(c: Context) = pode(c) && registro(c) != null

    /** Um evento de dia inteiro por dia, sempre o mesmo: o texto novo troca o anterior. */
    @Synchronized
    fun registrar(c: Context, dia: String, texto: String) {
        val cal = registro(c) ?: error("sem agenda"); val ini = LocalDate.parse(dia).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val ev = c.linhas(Events.CONTENT_URI, arrayOf(Events._ID), "${Events.CALENDAR_ID}=? AND ${Events.DTSTART}=? AND ${Events.TITLE}=? AND ${Events.DELETED}=0", arrayOf("$cal", "$ini", REGISTRO)) { it.getLong(0) }.firstOrNull()
        val v = ContentValues().apply { put(Events.DESCRIPTION, texto.take(8000)) } // o Google corta em 8192
        if (ev != null) { check(c.contentResolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, ev), v, null, null) == 1) { "não mudou" }; return }
        v.apply {
            put(Events.CALENDAR_ID, cal); put(Events.TITLE, REGISTRO); put(Events.DTSTART, ini); put(Events.DTEND, ini + 86_400_000L); put(Events.ALL_DAY, 1)
            put(Events.EVENT_TIMEZONE, "UTC"); put(Events.AVAILABILITY, Events.AVAILABILITY_FREE); put(Events.ACCESS_LEVEL, Events.ACCESS_PRIVATE)
        }
        c.contentResolver.insert(Events.CONTENT_URI, v) ?: error("não gravou")
    }

    /**
     * Eventos com "#cobrar" na descrição, que o Claude ou a pessoa cria. Só os de dono da própria agenda: um convite de fora não cobra ninguém nem é alterado.
     * shortcut: evento que se repete fica de fora, porque o "[feito" valeria para a série toda; tratar por ocorrência se um dia fizer falta.
     */
    fun cobrancas(c: Context): List<Item> = if (!pode(c)) emptyList() else try {
        val agora = LocalDateTime.now(); val dia = 86_400_000L; val ms = System.currentTimeMillis()
        c.linhas(Events.CONTENT_URI, arrayOf(Events._ID, Events.TITLE, Events.DTSTART, Events.ALL_DAY, Events.DESCRIPTION),
            "${Events.DESCRIPTION} LIKE '%#cobrar%' AND ${Events.DELETED}=0 AND ${Events.DTSTART} BETWEEN ? AND ? AND ${Events.RRULE} IS NULL AND ${Events.ORIGINAL_ID} IS NULL AND (${Events.ORGANIZER} IS NULL OR ${Events.ORGANIZER}=${Events.OWNER_ACCOUNT}) AND ${Events.STATUS} IS NOT ${Events.STATUS_CANCELED} AND $FORA",
            arrayOf("${ms - 9 * dia}", "${ms + 15 * dia}")) { q ->
            val t = Instant.ofEpochMilli(q.getLong(2)).atZone(if (q.getInt(3) == 1) ZoneOffset.UTC else zona)
            Regras.daAgenda(q.getLong(0), q.getString(1).orEmpty(), t.toLocalDate(), if (q.getInt(3) == 1) null else t.toLocalTime().withSecond(0).withNano(0), q.getString(4).orEmpty(), agora)
        }.filterNotNull().also { ultimas = it }
    } catch (e: Exception) { Log.w("Central", "cobranças da agenda", e); Diario.anotar("agenda: erro ${e.javaClass.simpleName}"); ultimas }
    /** Se a agenda falhar uma vez, vale a leitura anterior: lista vazia desmarcaria as cobranças. */
    private var ultimas = emptyList<Item>()

    /** Deixa na descrição o que a pessoa respondeu, para o Claude ler: "[feito 2026-12-30 14:10]" ou "[adiado 2026-12-30]". */
    fun anotar(c: Context, id: String, nota: String) { try {
        val u = ContentUris.withAppendedId(Events.CONTENT_URI, id.removePrefix("ag-").toLong()); val d = c.linhas(u, arrayOf(Events.DESCRIPTION)) { it.getString(0).orEmpty() }.firstOrNull() ?: return
        if ("[$nota]" !in d) c.contentResolver.update(u, ContentValues().apply { put(Events.DESCRIPTION, "$d\n[$nota]") }, null, null)
    } catch (e: Exception) { Diario.anotar("agenda: não anotou, ${e.javaClass.simpleName}") } }

    /** Dias no formato 2026-12-24; [ate] não entra. */
    fun eventos(c: Context, de: String, ate: String): JSONArray {
        fun ms(d: String) = LocalDate.parse(d).atStartOfDay(zona).toInstant().toEpochMilli()
        val uri = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, ms(de)); ContentUris.appendId(it, ms(ate) - 1) }.build()
        val avisos = HashMap<Long, JSONArray>(); val gente = HashMap<Long, JSONArray>()
        val campos = arrayOf(Instances.EVENT_ID, Instances.BEGIN, Instances.END, Instances.TITLE, Instances.ALL_DAY, Instances.DESCRIPTION, Instances.EVENT_LOCATION, Instances.RRULE, Instances.OWNER_ACCOUNT, Instances.HAS_ALARM, Instances.STATUS, Instances.ORIGINAL_ID)
        return JSONArray(c.linhas(uri, campos, "${Instances.VISIBLE}=1 AND $FORA", null, "${Instances.BEGIN} ASC") { q ->
            if (q.getInt(10) == Events.STATUS_CANCELED) return@linhas null
            val ev = q.getLong(0); val dia = q.getInt(4) == 1; val rec = !q.getString(7).isNullOrEmpty(); val origem = q.getString(11) // uma vez remarcada de um evento repetido
            fun quando(ms: Long) = JSONObject().apply {
                if (dia) put("date", Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString())
                else put("dateTime", Instant.ofEpochMilli(ms).atZone(zona).toLocalDateTime().withSecond(0).withNano(0).toString() + ":00")
            }
            val lem = if (q.getInt(9) == 0) JSONArray() else avisos.getOrPut(ev) {
                JSONArray(c.linhas(Reminders.CONTENT_URI, arrayOf(Reminders.MINUTES, Reminders.METHOD), "${Reminders.EVENT_ID}=?", arrayOf("$ev")) { r ->
                    JSONObject().put("minutes", r.getInt(0).coerceAtLeast(0)).put("method", if (r.getInt(1) == Reminders.METHOD_EMAIL) "email" else "popup")
                })
            }
            val dono = q.getString(8).orEmpty()
            val quem = gente.getOrPut(ev) {
                JSONArray(c.linhas(Attendees.CONTENT_URI, arrayOf(Attendees.ATTENDEE_EMAIL, Attendees.ATTENDEE_STATUS, Attendees.ATTENDEE_TYPE), "${Attendees.EVENT_ID}=?", arrayOf("$ev")) { a ->
                    JSONObject().put("self", a.getString(0).equals(dono, true)).put("resource", a.getInt(2) == Attendees.TYPE_RESOURCE)
                        .put("responseStatus", if (a.getInt(1) == Attendees.ATTENDEE_STATUS_DECLINED) "declined" else "accepted")
                })
            }
            JSONObject().put("id", if (rec) "${ev}_${q.getLong(1)}" else "$ev").put("summary", q.getString(3) ?: "").put("start", quando(q.getLong(1))).put("end", quando(q.getLong(2)))
                .put("description", q.getString(5).orEmpty()).put("location", q.getString(6).orEmpty()).put("cal", dono)
                .put("overrideReminders", lem).put("useDefaultReminders", false).put("attendees", quem).apply { if (rec) put("recurringEventId", "$ev") else if (!origem.isNullOrEmpty()) put("recurringEventId", origem) }
        }.filterNotNull())
    }

    private fun avisar(c: Context, ev: Long, minutos: JSONArray) {
        c.contentResolver.delete(Reminders.CONTENT_URI, "${Reminders.EVENT_ID}=?", arrayOf("$ev"))
        for (k in 0 until minutos.length()) c.contentResolver.insert(Reminders.CONTENT_URI, ContentValues().apply { put(Reminders.EVENT_ID, ev); put(Reminders.MINUTES, minutos.getJSONObject(k).getInt("minutes")); put(Reminders.METHOD, Reminders.METHOD_ALERT) })
    }

    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zona).toInstant().toEpochMilli()

    fun criar(c: Context, o: JSONObject): String {
        // A agenda principal de uma conta Google; sem ela, a primeira em que dá para escrever.
        val cal = c.linhas(Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.ACCOUNT_TYPE, Calendars.IS_PRIMARY), "${Calendars.CALENDAR_ACCESS_LEVEL}>=${Calendars.CAL_ACCESS_CONTRIBUTOR} AND ${Calendars.VISIBLE}=1 AND $FORA") { Triple(it.getLong(0), it.getString(1) == "com.google", it.getInt(2) == 1) }
            .sortedByDescending { (if (it.second) 2 else 0) + (if (it.third) 1 else 0) }.firstOrNull()?.first ?: error("sem agenda")
        // Dia inteiro: o Android guarda como meia-noite UTC, com o fim no dia seguinte ao último.
        val inteiro = o.optBoolean("allDay"); val quando = { k: String -> o.getString(k).let { if (inteiro) LocalDate.parse(it.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() else ms(it) } }
        val ini = quando("startTime"); val fim = quando("endTime"); val regra = o.optJSONArray("recurrenceData")?.optString(0)?.removePrefix("RRULE:")
        val v = ContentValues().apply {
            put(Events.CALENDAR_ID, cal); put(Events.TITLE, o.getString("summary")); put(Events.DESCRIPTION, o.optString("description")); put(Events.EVENT_LOCATION, o.optString("location"))
            put(Events.DTSTART, ini); put(Events.EVENT_TIMEZONE, if (inteiro) "UTC" else zona.id); put(Events.ALL_DAY, if (inteiro) 1 else 0)
            if (regra.isNullOrEmpty()) put(Events.DTEND, fim) else { put(Events.RRULE, regra); put(Events.DURATION, "PT${(fim - ini) / 60_000}M") }
            put(Events.AVAILABILITY, if (o.optString("availability").endsWith("FREE")) Events.AVAILABILITY_FREE else Events.AVAILABILITY_BUSY)
        }
        val ev = ContentUris.parseId(c.contentResolver.insert(Events.CONTENT_URI, v) ?: error("não gravou"))
        avisar(c, ev, o.optJSONArray("overrideReminders") ?: JSONArray())
        return "$ev"
    }

    /** Só mexe no que esta tela leu do celular. Uma vez de um evento repetido (id com "_") não é apagada: levaria a série toda. */
    private fun id(s: String) = s.toLongOrNull() ?: error("evento de fora ou repetido")
    fun mudarAvisos(c: Context, s: String, minutos: JSONArray) = avisar(c, s.substringBefore('_').toLongOrNull() ?: error("evento de fora"), minutos)
    /** Muda só o que veio em [o]. */
    fun mudar(c: Context, s: String, o: JSONObject) {
        val v = ContentValues().apply {
            if (o.has("summary")) put(Events.TITLE, o.getString("summary")); if (o.has("location")) put(Events.EVENT_LOCATION, o.getString("location"))
            if (o.has("startTime")) { put(Events.DTSTART, ms(o.getString("startTime"))); put(Events.DTEND, ms(o.getString("endTime"))); put(Events.ALL_DAY, 0); put(Events.EVENT_TIMEZONE, zona.id) }
        }
        if (v.size() > 0) check(c.contentResolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, id(s)), v, null, null) == 1) { "não mudou" }
        if (o.has("overrideReminders")) avisar(c, id(s), o.getJSONArray("overrideReminders"))
    }
    fun apagar(c: Context, s: String) { check(c.contentResolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, id(s)), null, null) == 1) { "não apagou" } }
}
