package com.egehew.emtra.render;

import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.OrderedText;

/** World text entry points added to MTR's GraphicsHolder. */
public interface PidsTextGraphics {

	void emtra$drawPidsText(String text, int x, int y, int color, boolean shadow, int light);

	void emtra$drawPidsText(MutableText text, int x, int y, int color, boolean shadow, int light);

	void emtra$drawPidsText(OrderedText text, int x, int y, int color, boolean shadow, int light);

	/** True when this GraphicsHolder renders into the world MultiBufferSource and all bridges were patched. */
	boolean emtra$canBatchWorldText();
}
