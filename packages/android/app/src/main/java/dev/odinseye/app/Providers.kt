package dev.odinseye.app

/** Who answers, and with which model and effort. */
class Providers(private val screen: MainActivity) {
    private val ui = screen.ui
    private val gateway get() = screen.gateway
    private val preferences get() = screen.preferences

    /** Shows what the server offers now, with what the user had chosen. */
    fun update(providers: List<Provider>) {
        ui.providers = providers
        val chosen = providers.find { it.id == preferences.getString("provider", null) }
        val freeModel = preferences.getString("free_model", null)
        val main = providers.firstOrNull()
        if (freeModel != null && main != null && chosen?.models.orEmpty().none { it.id == preferences.getString("model_${chosen?.id}", null) }) {
            choose(main)
            ui.status = screen.getString(R.string.model_gone, freeModel, main.name)
        } else {
            show(chosen ?: main)
        }
    }

    fun choose(provider: Provider) {
        show(provider)
        preferences.edit().putString("provider", provider.id).remove("free_model").apply()
    }

    /** Keeps the name too, to tell the user if the model goes away. */
    fun chooseFree(provider: Provider, model: Model) {
        choose(provider)
        setModel(model)
        preferences.edit().putString("free_model", model.name).apply()
    }

    fun add(name: String, url: String, key: String, model: String) {
        if (ui.isSavingProvider) return
        ui.isSavingProvider = true
        ui.providerStatus = null
        screen.inBackground({ gateway.addProvider(name, url, key, model) }) { result ->
            ui.isSavingProvider = false
            result.onSuccess {
                ui.isAddingProvider = false
                ui.providers += it
                choose(it)
            }.onFailure {
                if (it is NotPairedException) ui.isPairing = true
                ui.providerStatus = if (it is RefusedException) screen.getString(R.string.provider_refused) else screen.message(it)
            }
        }
    }

    fun delete(provider: Provider) = screen.load({ gateway.deleteProvider(provider.id) }) { screen.refresh() }

    /** Each provider keeps its own model and effort. */
    private fun show(provider: Provider?) {
        ui.provider = provider
        val model = preferences.getString("model_${provider?.id}", null)
        val effort = preferences.getString("effort_${provider?.id}", null)
        ui.model = provider?.models?.find { it.id == model }
        ui.effort = provider?.efforts?.find { it == effort }
    }

    fun setModel(model: Model?) {
        ui.model = model
        preferences.edit().putString("model_${ui.provider?.id}", model?.id).apply()
    }

    fun setEffort(effort: String?) {
        ui.effort = effort
        preferences.edit().putString("effort_${ui.provider?.id}", effort).apply()
    }
}
