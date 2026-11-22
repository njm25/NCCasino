package org.nc.nccasino.currency;

import org.nc.nccasino.Nccasino;

public class CurrencyManager {
	private final Nccasino plugin;
	private final CurrencyProvider standardProvider;
	/**
	 * Only created once Vault + economy are available; until then VAULT mode falls back to standardProvider.
	 * Created on demand, in step with DealerCurrencySettings, because an economy may register after NCCasino enabled.
	 */
	private CurrencyProvider vaultProvider;
	// CUSTOM not used this release: no customProvider instance; CUSTOM config falls back to standardProvider.

	public CurrencyManager(Nccasino plugin) {
		this.plugin = plugin;
		this.standardProvider = new StandardItemCurrencyProvider(plugin);
	}

	public CurrencyProvider getProvider(String internalName) {
		CurrencyMode mode = DealerCurrencySettings.getMode(plugin, internalName);
		return switch (mode) {
			case VAULT -> vaultOrStandardProvider();
			case CUSTOM -> standardProvider; // CUSTOM not in this release; use standard item currency
			case STANDARD -> standardProvider;
		};
	}

	private CurrencyProvider vaultOrStandardProvider() {
		if (vaultProvider == null && plugin.getVaultHook() != null && plugin.getVaultHook().isEconomyAvailable()) {
			vaultProvider = new VaultCurrencyProvider(plugin);
		}
		return vaultProvider != null ? vaultProvider : standardProvider;
	}
}

