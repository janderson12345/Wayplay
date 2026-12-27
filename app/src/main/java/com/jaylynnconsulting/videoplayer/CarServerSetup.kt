package com.jaylynnconsulting.videoplayer

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.InputCallback
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.model.signin.InputSignInMethod
import androidx.car.app.model.signin.PinSignInMethod
import androidx.car.app.model.signin.SignInTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Parked setup uses the same account APIs and saved servers as the phone. */
class CarServerSetup(context: CarContext, private val parked: () -> Boolean) : Screen(context) {
    private val servers = Servers(context)
    private val scope = MainScope()
    private var work: Job? = null
    private var page: Template = choices(R.string.add_server, Kind.entries.map { it.label }) {
        when (Kind.entries[it]) {
            Kind.JELLYFIN -> address()
            Kind.PLEX -> connect { plex() }
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) = scope.cancel()
        })
    }

    override fun onGetTemplate() = page

    private fun show(template: Template) {
        page = template
        invalidate()
    }

    private fun header(title: Int) = Header.Builder().setTitle(carContext.getString(title))
        .setStartHeaderAction(Action.BACK).build()

    private fun choices(title: Int, names: List<String>, choose: (Int) -> Unit): Template {
        val rows = ItemList.Builder()
        names.forEachIndexed { index, name ->
            rows.addItem(Row.Builder().setTitle(name).setOnClickListener {
                if (parked()) choose(index)
            }.build())
        }
        return ListTemplate.Builder().setHeader(header(title)).setSingleList(rows.build()).build()
    }

    private fun address() {
        val input = InputSignInMethod.Builder(object : InputCallback {
            override fun onInputSubmitted(text: String) {
                if (parked()) connect { jellyfin(text.trim()) }
            }
        }).setHint(carContext.getString(R.string.address_example)).setDefaultValue(servers.typed).build()
        show(SignInTemplate.Builder(input).setTitle(Kind.JELLYFIN.label)
            .setInstructions(carContext.getString(R.string.car_server_address))
            .setHeaderAction(Action.BACK).build())
    }

    private fun connect(request: suspend () -> Unit) {
        work?.cancel()
        show(ListTemplate.Builder().setHeader(header(R.string.connecting)).setLoading(true).build())
        work = scope.launch {
            try {
                request()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorPage(if (e is Address.Refused) e.message ?: e.said() else e.said())
            }
        }
    }

    private fun errorPage(message: String) {
        show(MessageTemplate.Builder(message).setHeader(header(R.string.add_server))
            .addAction(Action.Builder().setTitle(carContext.getString(R.string.tap_to_retry))
                .setOnClickListener { if (parked()) show(providerPage) }.build()).build())
    }

    private val providerPage = page

    private suspend fun jellyfin(typed: String) {
        val base = Address.parse(typed)
        servers.typed = typed
        val api = Jellyfin(base, servers.client)
        val code = try {
            withContext(Dispatchers.IO) { api.startQuickConnect() }
        } catch (_: SignedOut) {
            return errorPage(carContext.getString(R.string.quick_connect_off))
        }
        val login = approve(Kind.JELLYFIN, code.code, R.string.car_jellyfin_approve) {
            api.finishQuickConnect(code)
        } ?: return
        val name = withContext(Dispatchers.IO) { runCatching { api.name() }.getOrDefault(Kind.JELLYFIN.label) }
        if (!parked()) return
        servers.addJellyfin(name, base, login)
        finish()
    }

    private suspend fun plex() {
        val account = PlexAccount(servers.client)
        val code = withContext(Dispatchers.IO) { account.start() }
        val token = approve(Kind.PLEX, code.code, R.string.car_plex_approve) { account.finish(code) } ?: return
        val found = withContext(Dispatchers.IO) { account.servers(token) }
        if (!parked()) return
        fun save(index: Int) {
            servers.addPlex(found[index], token)
            finish()
        }
        when (found.size) {
            0 -> errorPage(carContext.getString(R.string.no_plex_server))
            1 -> save(0)
            else -> show(choices(R.string.which_server, found.map { it.name }, ::save))
        }
    }

    private suspend fun <T : Any> approve(kind: Kind, pin: String, instructions: Int, check: () -> T?): T? {
        show(SignInTemplate.Builder(PinSignInMethod(pin)).setTitle(kind.label)
            .setHeaderAction(Action.BACK).setInstructions(carContext.getString(instructions)).build())
        repeat(200) {
            delay(3000)
            if (!parked()) return null
            try {
                withContext(Dispatchers.IO) { check() }?.let { return it }
            } catch (e: java.io.IOException) {
                if (e !is java.net.SocketException && e !is java.net.UnknownHostException &&
                    e !is java.net.SocketTimeoutException) throw e
            }
        }
        errorPage(carContext.getString(R.string.code_expired))
        return null
    }
}
