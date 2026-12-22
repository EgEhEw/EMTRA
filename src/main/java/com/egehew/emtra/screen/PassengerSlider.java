package com.egehew.emtra.screen;

import org.mtr.mapping.holder.Text;
import org.mtr.mapping.mapper.SliderWidgetExtension;
import org.mtr.mapping.mapper.TextHelper;
import java.util.function.IntConsumer;

final class PassengerSlider extends SliderWidgetExtension {
	private final String label, unit;
	private final int min, max;
	private final IntConsumer change;

	PassengerSlider(int x,int y,int width,String label,String unit,int min,int max,IntConsumer change) {
		super(x,y,width,20);
		this.label=label;
		this.unit=unit;
		this.min=min;
		this.max=max;
		this.change=change;
	}

	void show(int value) {
		setValueMapped((value-min)/(double)(max-min));
		updateMessage2();
		setVisibleMapped(true);
	}

	private int value() { return min+(int)Math.round(getValueMapped()*(max-min)); }

	@Override protected void applyValue2() {
		if (change!=null) change.accept(value());
	}

	@Override protected void updateMessage2() {
		if (label!=null) setMessage2(new Text(TextHelper.literal(label+"  "+value()+unit).data));
	}
}
