package dev.nixoly.nixlib.economy;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.MockPlugin;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class VaultEconomyTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void fallsBackQuietlyWithoutVault() {
        PlayerMock player = server.addPlayer();

        assertThat(VaultEconomy.isAvailable()).isFalse();
        assertThat(VaultEconomy.balance(player)).isZero();
        assertThat(VaultEconomy.withdraw(player, 5)).isFalse();
        assertThat(VaultEconomy.deposit(player, 5)).isFalse();
        assertThat(VaultEconomy.format(3.5)).isEqualTo("3.50");
        assertThat(VaultEconomy.providerName()).isNull();
    }

    @Test
    void usesTheRegisteredProvider() {
        MockPlugin vault = MockBukkit.createMockPlugin("Vault");
        server.getServicesManager().register(Economy.class, fakeEconomy("Fake"), vault, ServicePriority.Normal);
        PlayerMock player = server.addPlayer();

        assertThat(VaultEconomy.isAvailable()).isTrue();
        assertThat(VaultEconomy.providerName()).isEqualTo("Fake");
        assertThat(VaultEconomy.deposit(player, 100)).isTrue();
        assertThat(VaultEconomy.has(player, 60)).isTrue();
        assertThat(VaultEconomy.withdraw(player, 60)).isTrue();
        assertThat(VaultEconomy.withdraw(player, 60)).isFalse();
        assertThat(VaultEconomy.balance(player)).isEqualTo(40);
        assertThat(VaultEconomy.withdraw(player, -1)).isFalse();
        assertThat(VaultEconomy.format(40)).isEqualTo("$40.0");
    }

    @Test
    void aBetterProviderThatRegistersLaterTakesOver() {
        MockPlugin vault = MockBukkit.createMockPlugin("Vault");
        server.getServicesManager().register(Economy.class, fakeEconomy("First"), vault, ServicePriority.Normal);
        assertThat(VaultEconomy.providerName()).isEqualTo("First");

        server.getServicesManager().register(Economy.class, fakeEconomy("Better"), vault, ServicePriority.Highest);
        assertThat(VaultEconomy.providerName()).isEqualTo("Better");

        server.getServicesManager().unregisterAll(vault);
        assertThat(VaultEconomy.isAvailable()).isFalse();
    }

    @Test
    void refusesInfiniteDeposits() {
        MockPlugin vault = MockBukkit.createMockPlugin("Vault");
        server.getServicesManager().register(Economy.class, fakeEconomy("Fake"), vault, ServicePriority.Normal);
        PlayerMock player = server.addPlayer();

        assertThat(VaultEconomy.deposit(player, Double.POSITIVE_INFINITY)).isFalse();
        assertThat(VaultEconomy.balance(player)).isZero();
    }

    private static Economy fakeEconomy(String name) {
        Map<UUID, Double> balances = new HashMap<>();
        return (Economy) Proxy.newProxyInstance(Economy.class.getClassLoader(), new Class<?>[]{Economy.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "getName":
                    return name;
                case "isEnabled":
                    return true;
                case "format":
                    return "$" + args[0];
                case "getBalance":
                    return balances.getOrDefault(((OfflinePlayer) args[0]).getUniqueId(), 0.0D);
                case "has":
                    return balances.getOrDefault(((OfflinePlayer) args[0]).getUniqueId(), 0.0D) >= (double) args[1];
                case "depositPlayer":
                case "withdrawPlayer": {
                    UUID id = ((OfflinePlayer) args[0]).getUniqueId();
                    double amount = (double) args[1];
                    double next = balances.getOrDefault(id, 0.0D) + (method.getName().startsWith("deposit") ? amount : -amount);
                    balances.put(id, next);
                    return new EconomyResponse(amount, next, EconomyResponse.ResponseType.SUCCESS, null);
                }
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                case "toString":
                    return "FakeEconomy";
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        });
    }
}
