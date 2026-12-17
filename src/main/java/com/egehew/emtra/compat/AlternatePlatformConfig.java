package com.egehew.emtra.compat;

import com.egehew.emtra.EmtraMod;
import org.spongepowered.asm.service.MixinService;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Properties;

/** Common config read before applying the routing mixins, on both loaders. */
public final class AlternatePlatformConfig {

	public enum Provider { EMTRA, MAGIC }

	private static final Path FILE = Path.of("config", "emtra-common.properties");
	private static final String KEY = "alternatePlatformSystem";
	private static final String KEY_CREATE_SIGNALS = "createStyleSignals";
	private static final Provider STARTUP_PROVIDER;
	private static Provider configuredProvider;
	private static volatile boolean createStyleSignals;

	static {
		final Properties loaded = loadProperties();
		STARTUP_PROVIDER = parseProvider(loaded);
		configuredProvider = STARTUP_PROVIDER;
		createStyleSignals = parseCreateSignals(loaded);
	}

	private AlternatePlatformConfig() {
	}

	public static boolean isMagicPresent() {
		return Magic.PRESENT;
	}

	public static boolean isMagicConfigButtonPresent() {
		return Magic.CONFIG_BUTTON_PRESENT;
	}

	public static Provider getActiveProvider() {
		return isMagicPresent() ? STARTUP_PROVIDER : Provider.EMTRA;
	}

	public static synchronized Provider getConfiguredProvider() {
		return configuredProvider;
	}

	public static synchronized void setConfiguredProvider(Provider provider) {
		if (write(provider, createStyleSignals)) {
			configuredProvider = provider;
		}
	}

	public static boolean isCreateStyleSignalsEnabled() {
		return createStyleSignals;
	}

	public static synchronized void setCreateStyleSignalsEnabled(boolean enabled) {
		if (write(configuredProvider, enabled)) {
			createStyleSignals = enabled;
		} else {
			createStyleSignals = enabled;
		}
	}

	private static Properties loadProperties() {
		final Properties properties = new Properties();
		if (Files.notExists(FILE)) {
			write(Provider.EMTRA, true);
			properties.setProperty(KEY, Provider.EMTRA.name());
			properties.setProperty(KEY_CREATE_SIGNALS, "true");
			return properties;
		}
		try (InputStream stream = Files.newInputStream(FILE)) {
			properties.load(stream);
			if (!properties.containsKey(KEY_CREATE_SIGNALS)) {
				properties.setProperty(KEY_CREATE_SIGNALS, "true");
				write(parseProvider(properties), true);
			}
			return properties;
		} catch (IOException exception) {
			EmtraMod.LOGGER.warn("Could not read common config from {}. Using defaults.", FILE, exception);
			return properties;
		}
	}

	private static Provider parseProvider(Properties properties) {
		try {
			return Provider.valueOf(properties.getProperty(KEY, Provider.EMTRA.name()).trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException exception) {
			EmtraMod.LOGGER.warn("Invalid {} in {}. Using EMTRA.", KEY, FILE, exception);
			return Provider.EMTRA;
		}
	}

	private static boolean parseCreateSignals(Properties properties) {
		final String raw = properties.getProperty(KEY_CREATE_SIGNALS, "true").trim();
		return !"false".equalsIgnoreCase(raw);
	}

	private static boolean write(Provider provider, boolean signalsEnabled) {
		try {
			Files.createDirectories(FILE.getParent());
			final Path temp = Files.createTempFile(FILE.getParent(), "emtra-common-", ".tmp");
			try {
				final String content = "# Alternate platform system: EMTRA or MAGIC. Restart after changing.\n"
						+ KEY + "=" + provider.name() + "\n"
						+ "# Create-style block signalling (Signal Box + Chain Signals). Can be toggled live via /emtra signals or Config screen.\n"
						+ KEY_CREATE_SIGNALS + "=" + signalsEnabled + "\n";
				Files.writeString(temp, content);
				try {
					Files.move(temp, FILE, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
				} catch (AtomicMoveNotSupportedException ignored) {
					Files.move(temp, FILE, StandardCopyOption.REPLACE_EXISTING);
				}
			} finally {
				Files.deleteIfExists(temp);
			}
			return true;
		} catch (IOException exception) {
			EmtraMod.LOGGER.warn("Could not save common config to {}", FILE, exception);
			return false;
		}
	}

	private static final class Magic {
		private static final boolean PRESENT = detect("org/justnoone/jme/rail/AlternativePlatformRegistry.class");
		private static final boolean CONFIG_BUTTON_PRESENT = detect("org/justnoone/jme/mixin/ConfigScreenMagicSettingsButtonMixin.class");

		private static boolean detect(String resourcePath) {
			// Checking the resource also works through Connector and avoids loading MTR during mixin discovery.
			try (InputStream stream = MixinService.getService().getResourceAsStream(resourcePath)) {
				return stream != null;
			} catch (IOException exception) {
				throw new IllegalStateException("Could not check for MAGIC MTR", exception);
			}
		}
	}
}
