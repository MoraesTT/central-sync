package br.central.app

import android.app.Application

class CentralApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Dados.iniciar(this)
        Agenda.canais(this)
        Banco.iniciar(this)
        Agenda.reagendar(this)
        Gastos.iniciar(this)
    }
}
