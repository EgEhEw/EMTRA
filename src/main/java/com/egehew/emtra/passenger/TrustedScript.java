package com.egehew.emtra.passenger;

import org.mtr.libraries.com.google.gson.Gson;

/** Optional JCM bridge, only reached after local session approval. Never used by the pack parser. */
public final class TrustedScript {
	private static final String RHINO="com.lx862.mtrscripting.lib.org.mozilla.javascript.";
	private static final String FACTORY="com.lx862.mtrscripting.core.rhinojs.MTRRhinoContextFactory";
	private static final Gson JSON=new Gson();

	public static boolean available() {
		try {
			Class.forName(FACTORY,false,TrustedScript.class.getClassLoader());
			return true;
		} catch (ClassNotFoundException | LinkageError missing) { return false; }
	}

	static void render(MultimediaScript script,MultimediaScript.Canvas screen,MultimediaScript.Trip trip) throws Exception {
		if (!script.trusted()) throw new SecurityException("Script is sandboxed");
		// A fresh JCM context keeps globals private and uses JCM's instruction watchdog.
		Class<?> factory=Class.forName(FACTORY),context=Class.forName(RHINO+"Context");
		Class<?> scopeType=Class.forName(RHINO+"Scriptable"),objects=Class.forName(RHINO+"ScriptableObject");
		Object cx=factory.getMethod("enterContext").invoke(factory.getConstructor().newInstance());
		try {
			context.getMethod("setOptimizationLevel",int.class).invoke(cx,-1);
			context.getMethod("setLanguageVersion",int.class).invoke(cx,context.getField("VERSION_ES6").getInt(null));
			context.getMethod("setInstructionObserverThreshold",int.class).invoke(cx,5000);
			Object scope=context.getMethod("initStandardObjects").invoke(cx);
			Object canvas=context.getMethod("javaToJS",Object.class,scopeType).invoke(null,screen,scope);
			objects.getMethod("putProperty",scopeType,String.class,Object.class).invoke(null,scope,"screen",canvas);
			String code="var mods="+JSON.toJson(MultimediaScript.modules())+";\n"+script.source+"\nrender(screen,Object.freeze("+JSON.toJson(trip)+"));";
			if (script.trusted()) context.getMethod("evaluateString",scopeType,String.class,String.class,int.class,Object.class)
					.invoke(cx,scope,code,script.id,1,null);
		} finally { context.getMethod("exit").invoke(null); }
	}
}
