package com.egehew.emtra.signal;

import java.lang.reflect.Field;
import java.util.Arrays;

import static com.egehew.emtra.signal.SignalAspectConfig.LampColor.*;

/** Physical lamp order, top to bottom. Codes 2-4 are the original screen packet values. */
public enum SignalHead {
	UNKNOWN(0, 0, 0, 0, 0),
	TWO(2, 2, 1, 1, 0),
	THREE(3, 3, 0, 1, 2),
	FOUR(4, 4, 1, 2, 3),
	BLUE_TWO(5, 2, 0, 0, 1),
	PT4(6, 4, 1, 3, 2),
	DE_MAIN(7, 4, 1, 2, 0),
	DE_BLOCK(8, 3, 1, 1, 0),
	DE_DISTANT(9, 3, 1, 2, 2);

	private static final SignalHead[] HEADS = values();
	public final int code, count;
	private final int green, yellow, red;

	SignalHead(int code, int count, int green, int yellow, int red) {
		this.code = code;
		this.count = count;
		this.green = green;
		this.yellow = yellow;
		this.red = red;
	}

	public boolean magic() {
		return this == PT4 || this == DE_MAIN || this == DE_BLOCK || this == DE_DISTANT;
	}

	public static SignalHead fromCode(int code) {
		for (SignalHead head : HEADS) if (head.code == code) return head;
		return UNKNOWN;
	}

	// No MAGIC classes in the constant pool. Only inspect its public enum on installed versions.
	private static final ClassValue<Field> MAGIC_TYPE = new ClassValue<>() {
		@Override protected Field computeValue(Class<?> type) {
			try {
				return type.getField("type");
			} catch (ReflectiveOperationException | SecurityException ignored) {
				return null;
			}
		}
	};

	public static SignalHead detect(Object block) {
		if (block == null) return UNKNOWN;
		for (Class<?> type = block.getClass(); type != null; type = type.getSuperclass()) {
			if (type.getName().equals("org.justnoone.jme.block.BlockMagicSignal")) {
				try {
					Field field = MAGIC_TYPE.get(type);
					if (field != null && field.get(block) instanceof Enum<?> variant) return magicType(variant.name());
				} catch (IllegalAccessException | SecurityException ignored) {}
				return UNKNOWN;
			}
			final String name = type.getSimpleName();
			if (name.equals("BlockSignalLight2Aspect1") || name.equals("BlockSignalLight2Aspect2")) return BLUE_TWO;
			if (name.contains("2Aspect")) return TWO;
			if (name.contains("3Aspect")) return THREE;
			if (name.contains("4Aspect")) return FOUR;
		}
		return UNKNOWN;
	}

	public static SignalHead magicType(String variant) {
		return switch (variant) {
			case "PT4", "PT4_HEAD" -> PT4;
			case "DE_MAIN" -> DE_MAIN;
			case "DE_BLOCK" -> DE_BLOCK;
			case "DE_DISTANT" -> DE_DISTANT;
			default -> UNKNOWN;
		};
	}

	public void resetColors(SignalAspectConfig config) {
		config.layoutAspects = count;
		config.headCode = code;
		Arrays.fill(config.greenSlots, OFF);
		Arrays.fill(config.yellowSlots, OFF);
		Arrays.fill(config.redSlots, OFF);
		config.greenSlots[green] = this == BLUE_TWO ? BLUE : GREEN;
		config.yellowSlots[yellow] = this == DE_BLOCK ? GREEN : YELLOW;
		config.redSlots[red] = this == DE_DISTANT ? YELLOW : RED;
	}

	/** Return an independent editor copy. A layout change must never mutate the synced box. */
	public SignalAspectConfig adapt(SignalAspectConfig source) {
		if (this == UNKNOWN) return source.copy();
		SignalAspectConfig result = source.copy();
		SignalHead old = source.head();
		if (!source.customEnabled || old != this) {
			resetColors(result);
			if (source.customEnabled) {
				SignalAspectConfig defaults = new SignalAspectConfig();
				old.resetColors(defaults);
				adaptRow(source.greenSlots, defaults.greenSlots, result.greenSlots, old.green, green, source.posOverride);
				adaptRow(source.yellowSlots, defaults.yellowSlots, result.yellowSlots, old.yellow, yellow, source.posOverride);
				adaptRow(source.redSlots, defaults.redSlots, result.redSlots, old.red, red, source.posOverride);
			}
		}
		if (magic()) result.posOverride = false; // MAGIC has fixed OBJ lenses
		if (!result.posOverride) result.resetPositionsForAspects(count);
		return result;
	}

	private void adaptRow(SignalAspectConfig.LampColor[] source, SignalAspectConfig.LampColor[] defaults,
						  SignalAspectConfig.LampColor[] target, int previous, int next, boolean customPosition) {
		if (customPosition && !magic()) {
			System.arraycopy(source, 0, target, 0, source.length);
		} else if (!Arrays.equals(source, defaults)) {
			Arrays.fill(target, OFF);
			// Carry an edited primary lamp (including a blink) with its function.
			for (int i = 0; i < source.length; i++) {
				if (source[i] != OFF && i != previous) target[Math.min(i, count - 1)] = source[i];
			}
			if (source[previous] != OFF) target[next] = source[previous];
		}
	}

	/** MAGIC 1.6.1 visits PT4 lenses by index and German lenses by texture name. */
	public int magicSlot(String model, String color) {
		if (this == PT4) {
			int index = model.isEmpty() ? -1 : model.charAt(model.length() - 1) - '0';
			return index >= 0 && index < count ? index : -1;
		}
		return switch (color) {
			case "red" -> red;
			case "yellow" -> yellow;
			case "green" -> green;
			case "white" -> this == DE_DISTANT ? 0 : count - 1;
			default -> -1;
		};
	}
}
