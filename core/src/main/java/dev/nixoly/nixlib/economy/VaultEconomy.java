package dev.nixoly.nixlib.economy;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.Locale;

public final class VaultEconomy {

    private VaultEconomy() {
    }

    public static boolean isAvailable() {
        return Bukkit.getPluginManager().getPlugin("Vault") != null && Hook.economy() != null;
    }

    public static String providerName() {
        Economy economy = economy();
        return economy == null ? null : economy.getName();
    }

    public static double balance(OfflinePlayer player) {
        Economy economy = economy();
        return economy == null ? 0.0D : economy.getBalance(player);
    }

    public static boolean has(OfflinePlayer player, double amount) {
        if (amount <= 0.0D) {
            return true;
        }
        Economy economy = economy();
        return economy != null && economy.has(player, amount);
    }

    public static boolean withdraw(OfflinePlayer player, double amount) {
        if (amount < 0.0D || Double.isNaN(amount)) {
            return false;
        }
        Economy economy = economy();
        if (economy == null || !economy.has(player, amount)) {
            return false;
        }
        return succeeded(economy.withdrawPlayer(player, amount));
    }

    public static boolean deposit(OfflinePlayer player, double amount) {
        if (amount < 0.0D || Double.isNaN(amount)) {
            return false;
        }
        Economy economy = economy();
        return economy != null && succeeded(economy.depositPlayer(player, amount));
    }

    public static String format(double amount) {
        Economy economy = economy();
        return economy == null ? String.format(Locale.ROOT, "%.2f", amount) : economy.format(amount);
    }

    static void reset() {
        Hook.cached = null;
    }

    private static Economy economy() {
        if (Bukkit.getPluginManager().getPlugin("Vault") == null) {
            return null;
        }
        return Hook.economy();
    }

    private static boolean succeeded(EconomyResponse response) {
        return response != null && response.transactionSuccess();
    }

    private static final class Hook {

        static volatile Economy cached;

        static Economy economy() {
            Economy current = cached;
            if (current != null && current.isEnabled()) {
                return current;
            }
            RegisteredServiceProvider<Economy> registration = Bukkit.getServicesManager().getRegistration(Economy.class);
            current = registration == null ? null : registration.getProvider();
            cached = current;
            return current;
        }
    }
}
