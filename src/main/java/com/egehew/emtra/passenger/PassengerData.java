package com.egehew.emtra.passenger;

import org.mtr.core.data.VehicleExtraData;
import org.mtr.core.data.VehicleRidingEntity;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.core.serializer.WriterBase;

public final class PassengerData {
	public interface Holder { PassengerData emtra$passengers(); }
	public static PassengerData of(Object target) { return ((Holder) target).emtra$passengers(); }
	private static final PassengerSettings DEFAULT = new PassengerSettings();
	private PassengerSettings settings = DEFAULT;
	private String encoded = "";
	private long departure, depotRoute;
	private String depotNumber = "";
	public long depotRoute() { return depotRoute; }
	public String depotNumber() { return depotNumber; }

	/** MTR briefly clears the current route at dispatch and at turnbacks. */
	public long automaticRoute(boolean running,long current,long next,long previous,java.util.function.LongPredicate known) {
		if (!running) return settings.digital && !powered(false) ? 0 : depotRoute;
		if (current!=0 && known.test(current)) return current;
		if (next!=0 && known.test(next)) return next;
		if (previous!=0 && known.test(previous)) return previous;
		return depotRoute;
	}

	// The driver can be seated with ATO selected before MTR marks the train on route.
	// Only scan parked, driveable vehicles, on the simulation side.
	private boolean driverPresent;
	private final java.util.function.Consumer<VehicleRidingEntity> checkDriver =
			rider -> driverPresent |= rider.isDriver();

	public boolean shouldPower(boolean onRoute, VehicleExtraData extra) {
		if (onRoute) return true;
		if (!extra.getIsManualAllowed()) return false;
		driverPresent = false;
		extra.iterateRidingEntities(checkDriver);
		return driverPresent;
	}

	public boolean powered(boolean onRoute) {
		return onRoute || departure > 0;
	}

	private boolean dirty;

	public PassengerSettings settings() { return settings; }
	public long departure() { return departure; }

	public void save(PassengerSettings draft) {
		settings = PassengerSettings.decode(draft.encode());
		encoded = settings.encode();
	}

	public void update(PassengerData depot, boolean powered, long routeId, String routeNumber) {
		long start = powered ? (departure == 0 ? System.currentTimeMillis() : departure) : 0;
		if (settings != depot.settings || start != departure || depotRoute != routeId || !depotNumber.equals(routeNumber)) {
			depotRoute=routeId;
			depotNumber=routeNumber;
			settings = depot.settings;
			encoded = depot.encoded;
			departure = start;
			dirty = true;
		}
	}

	public void copyFrom(PassengerData source) {
		settings = source.settings;
		encoded = source.encoded;
		departure = source.departure;
		depotRoute = source.depotRoute;
		depotNumber = source.depotNumber;
		dirty = false;
	}

	public boolean consumeDirty() {
		boolean result = dirty;
		dirty = false;
		return result;
	}

	public void read(ReaderBase reader) {
		reader.unpackString("emtraPassengerInfo", raw -> {
			if (!encoded.equals(raw)) {
				settings = PassengerSettings.decode(raw);
				encoded = settings.encode();
			}
		});
		depotRoute = reader.getLong("emtraDepotRoute",depotRoute);
		reader.unpackString("emtraDepotNumber", value -> depotNumber=value);
		departure = reader.getLong("emtraDeparture", departure);
	}

	public void write(WriterBase writer) {
		writer.writeString("emtraPassengerInfo", encoded);
		writer.writeLong("emtraDeparture", departure);
		writer.writeLong("emtraDepotRoute",depotRoute);
		writer.writeString("emtraDepotNumber",depotNumber);
	}
}
