package com.egehew.emtra.duck;

/** Duck interface on MTR {@code BlockSignalBase.BlockEntityBase} storing linked EMTRA Signal Box positions. */
public interface IMtrSignalLink {
	long NO_LINK = Long.MIN_VALUE;

	long emtra$getLinkedSignalBox(boolean isBackSide);

	void emtra$setLinkedSignalBox(boolean isBackSide, long blockPosLong);

	default boolean emtra$hasLinkedSignalBox(boolean isBackSide) {
		return emtra$getLinkedSignalBox(isBackSide) != NO_LINK;
	}
}
