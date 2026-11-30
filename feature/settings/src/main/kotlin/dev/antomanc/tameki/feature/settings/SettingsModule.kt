package dev.antomanc.tameki.feature.settings

import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val settingsModule = module {
    viewModel { BalanceCheckViewModel(get(), get(), get(), get()) }
    viewModel {
        val config = get<SettingsConfig>()
        SettingsViewModel(
            settings = get(),
            settingsImpl = get(),
            accounts = get(),
            categories = get(),
            transactions = get(),
            backup = get(),
            backupPasswords = get(),
            csv = get(),
            exchangeRates = get(),
            captureBridge = get(),
            nanoBridge = get(),
            clock = get(),
            versionName = config.versionName,
            isDebug = config.isDebug,
            suggestionScans = get(),
        )
    }
}
