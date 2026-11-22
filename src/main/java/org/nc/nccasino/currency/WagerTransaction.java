package org.nc.nccasino.currency;

import java.util.function.IntConsumer;

import org.bukkit.entity.Player;

/**
 * Game-neutral wager debit helper -- decimal-aware for Vault (exact
 * fractional stakes), whole-unit for every other {@link CurrencyProvider}
 * mode, and, critically, never treats a preceding balance check as proof a
 * debit succeeded. The transaction's own result is authoritative: a Vault
 * economy call can report a sufficient balance and then still fail the
 * actual withdrawal, and a whole-unit provider's {@code withdraw} can come
 * back short while still holding part of the stake, which is then given
 * back here or handed to the caller to bank.
 *
 * <p>This is the extracted, game-neutral twin of Blackjack's
 * {@code BlackjackWagerTransaction} -- any game that needs the same
 * debit-with-rollback contract (Slots included) should use this rather than
 * depending on a Blackjack-specific class.
 */
public final class WagerTransaction {

    private WagerTransaction() {
    }

    /**
     * @param unreturned told how many units a refused debit took and could
     *     not give back, so the caller can bank or queue them -- a failed
     *     give-back must never be dropped on the floor
     * @return whether exactly {@code amount} was actually debited from {@code player}'s balance via {@code provider}
     */
    public static boolean tryWithdraw(
        CurrencyProvider provider, Player player, String internalName, double amount, IntConsumer unreturned) {

        if (provider == null || amount <= 0.0) {
            return false;
        }
        if (provider.getMode() == CurrencyMode.VAULT && provider instanceof VaultCurrencyProvider vaultProvider) {
            return vaultProvider.withdrawDecimal(player, internalName, MoneyHelper.clampNonNegative(MoneyHelper.bd(amount)));
        }

        int requiredAmount = MoneyHelper.toWagerUnits(amount);
        if (requiredAmount <= 0) {
            return false;
        }

        int withdrawn = provider.withdraw(player, internalName, requiredAmount);
        if (withdrawn == requiredAmount) {
            return true;
        }
        if (withdrawn > 0 && !provider.deposit(player, internalName, withdrawn)) {
            // The provider kept part of a debit it then refused (for
            // StandardItemCurrencyProvider: what it could not put back into
            // the slots it came from) and the plain give-back did not fit
            // either. The caller owns the route for money still owed.
            unreturned.accept(withdrawn);
        }
        return false;
    }
}
