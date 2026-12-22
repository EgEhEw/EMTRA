package com.egehew.emtra.passenger;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.stream.Stream;

/** Local presets stay in the current Minecraft instance. Only applied settings are sent to the depot. */
public final class PassengerPresets {
	private final Path folder;
	public PassengerPresets(Path folder) { this.folder=folder; }

	private Path file(String name) throws IOException {
		String trimmed=name.strip();
		if (trimmed.isEmpty() || !trimmed.matches("[\\p{L}\\p{N} _-]{1,48}"))
			throw new IOException("Use letters, digits, spaces, - or _");
		return folder.resolve(trimmed+".json");
	}

	public List<String> names() throws IOException {
		if (!Files.isDirectory(folder)) return List.of();
		try (Stream<Path> files=Files.list(folder)) {
			return files.filter(Files::isRegularFile).map(p->p.getFileName().toString())
					.filter(n->n.endsWith(".json")).map(n->n.substring(0,n.length()-5))
					.sorted(String.CASE_INSENSITIVE_ORDER).toList();
		}
	}

	public PassengerSettings load(String name) throws IOException {
		try {
			return PassengerSettings.parse(Files.readString(file(name)));
		} catch (RuntimeException malformed) {
			throw new IOException("Invalid preset",malformed);
		}
	}

	public boolean save(String name, PassengerSettings settings, boolean overwrite) throws IOException {
		Path destination=file(name);
		Files.createDirectories(folder);
		if (!overwrite && Files.exists(destination)) return false;
		Path tmp=Files.createTempFile(folder,"preset-",".tmp");
		try {
			Files.writeString(tmp,settings.encode());
			if (overwrite) Files.move(tmp,destination,StandardCopyOption.REPLACE_EXISTING);
			else Files.move(tmp,destination);
		} finally {
			Files.deleteIfExists(tmp);
		}
		return true;
	}
}
