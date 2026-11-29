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
	private static final Provider STARTUP_PROVIDER = load();
	private static Provider configuredProvider = STARTUP_PROVIDER;

	private AlternatePlatformConfig() {
	}

	public static boolean isMagicPresent() {
		return Magic.PRESENT;
	}

	public static Provider getActiveProvider() {
		return isMagicPresent() ? STARTUP_PROVIDER : Provider.EMTRA;
	}

	public static synchronized Provider getConfiguredProvider() {
		return configuredProvider;
	}

	public static synchronized void setConfiguredProvider(Provider provider) {
		if (write(provider)) {
			configuredProvider = provider;
		}
	}

	private static Provider load() {
		if (Files.notExists(FILE)) {
			write(Provider.EMTRA);
			return Provider.EMTRA;
		}
		try (InputStream stream = Files.newInputStream(FILE)) {
			final Properties properties = new Properties();
			properties.load(stream);
			return Provider.valueOf(properties.getProperty(KEY, Provider.EMTRA.name()).trim().toUpperCase(Locale.ROOT));
		} catch (IOException | IllegalArgumentException exception) {
			EmtraMod.LOGGER.warn("Could not read the alternate platform system from {}. Using EMTRA.", FILE, exception);
			return Provider.EMTRA;
		}
	}

	private static boolean write(Provider provider) {
		try {
			Files.createDirectories(FILE.getParent());
			final Path temp = Files.createTempFile(FILE.getParent(), "emtra-common-", ".tmp");
			try {
				Files.writeString(temp, "# Alternate platform system: EMTRA or MAGIC. Restart after changing.\n" + KEY + "=" + provider.name() + "\n");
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
			EmtraMod.LOGGER.warn("Could not save the alternate platform system to {}", FILE, exception);
			return false;
		}
	}

	private static final class Magic {
		private static final boolean PRESENT = detect();

		private static boolean detect() {
			// Checking the resource also works through Connector and avoids loading MTR during mixin discovery.
			try (InputStream stream = MixinService.getService().getResourceAsStream("org/justnoone/jme/rail/AlternativePlatformRegistry.class")) {
				return stream != null;
			} catch (IOException exception) {
				throw new IllegalStateException("Could not check for MAGIC MTR", exception);
			}
		}
	}
}
