package com.egehew.emtra.screen;

import com.egehew.emtra.passenger.*;
import com.egehew.emtra.passenger.PassengerSettings.Sizing;
import com.egehew.emtra.passenger.SurfaceLayout.Slot;
import com.egehew.emtra.passenger.SurfaceLayout.UV;
import org.mtr.core.data.Depot;
import org.mtr.core.data.Siding;
import org.mtr.core.operation.UpdateDataRequest;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.LongArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.mtr.mapping.holder.ClickableWidget;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.Screen;
import org.mtr.mapping.holder.Text;
import org.mtr.mapping.mapper.*;
import org.mtr.mapping.tool.TextCase;
import org.mtr.mod.InitClient;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.client.MinecraftClientData;
import org.mtr.mod.packet.PacketUpdateData;
import org.mtr.mod.screen.DashboardListItem;
import org.mtr.mod.screen.DashboardListSelectorScreen;
import org.mtr.mod.screen.MTRScreenBase;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.IntConsumer;

/** All depot edits are staged until Save. Presets are client-local snapshots of the draft. */
public final class PassengerScreen extends MTRScreenBase {
	private static final String[] TABS={"Route Map","Multimedia","Posters","General"};
	private static final String[] MODES={"Automatic","Manual","PNG","Off"};
	private static final String MEDIA="multimedia/media", WALL="multimedia/wallpapers", MAP="route_maps/custom";
	private final Depot depot;
	private final Siding siding;
	private PassengerSettings s;
	private final PassengerPresets presets=new PassengerPresets(Path.of("config","emtra","passenger-presets"));
	private final List<ButtonWidgetExtension> buttons=new ArrayList<>();
	private final List<ButtonWidgetExtension> thumbnails=new ArrayList<>();
	private List<String> pageImages=List.of();
	private static final int GRID=3;
	private final String[] markers=new String[GRID*GRID];
	private static final String PACKS="gif_packs";
	private String mediaPack="";
	private int packPage,posterIndex;
	private String previewedPoster;
	private long galleryTime;
	private List<Long> previewIds=List.of();
	private int previewIndex;
	private List<String> previewCars=List.of();
	private final Runnable[] actions=new Runnable[32];
	private final PassengerSlider[] sliders=new PassengerSlider[4];
	private TextFieldWidgetExtension nameField;
	private int tab, used, left, width, page, pages, slotPage;
	private static final String SCREENS="screens", SCRIPTS=MultimediaScript.FOLDER, ROUTE_SCRIPTS=MultimediaScript.ROUTES;
	private final LinkedHashSet<Slot> selectedScreens=new LinkedHashSet<>();
	private Slot focusScreen;
	private List<Slot> screenSlots=List.of();
	private List<List<Slot>> screenPages=List.of();
	private Slot previewScreen;
	private int screenColumn;
	private boolean confirmReset,returnToScreens,syncScreenPage;
	private boolean scriptPicker() { return picker.equals(SCRIPTS) || picker.equals(ROUTE_SCRIPTS); }
	private String focusKey() { return focusScreen==null ? "" : focusScreen.key(); }
	private List<String> targetKeys() {
		if (selectedScreens.isEmpty()) return List.of("");
		List<String> keys=new ArrayList<>(selectedScreens.size());
		for (Slot slot:selectedScreens) keys.add(slot.key());
		return keys;
	}
	private String commonScript() {
		var keys=targetKeys();
		String first=s.script(keys.get(0));
		for (int i=1;i<keys.size();i++) if (!first.equals(s.script(keys.get(i)))) return null;
		return first;
	}
	private List<String> commonPlaylist() {
		var keys=targetKeys();
		var first=s.playlist(keys.get(0));
		for (int i=1;i<keys.size();i++) if (!first.equals(s.playlist(keys.get(i)))) return null;
		return first;
	}
	private boolean anyPlaylistNonEmpty() {
		for (String key:targetKeys()) if (!s.playlist(key).isEmpty()) return true;
		return false;
	}
	private boolean anyScriptNonEmpty() {
		for (String key:targetKeys()) if (!s.script(key).isEmpty()) return true;
		return false;
	}
	private boolean anySelectedCustom() {
		for (Slot slot:selectedScreens) if (s.screens.containsKey(slot.key())) return true;
		return false;
	}
	private boolean allSelectedCustom() {
		for (Slot slot:selectedScreens) if (!s.screens.containsKey(slot.key())) return false;
		return !selectedScreens.isEmpty();
	}
	private String picker="", selected="", status="", overwrite="";
	private boolean preview;
	private long bootTime;
	private PassengerSettings snapshot;
	private SurfaceLayout.Size size;
	private List<Slot> targets=List.of();
	private List<PassengerSurfaces.PosterTile> posterPreview=List.of();
	private static final String POOL="poster_pool", POSTERS="posters";
	private List<Slot> slots=List.of();

	public PassengerScreen(ScreenExtension parent,Depot depot,Siding siding) {
		super(parent);
		this.siding=siding;
		this.depot=depot;
		s=PassengerSettings.decode(PassengerData.of(depot).settings().encode());
	}

	@Override protected void init2() {
		width=Math.min(464,getWidthMapped()-12);
		left=(getWidthMapped()-width)/2;
		buttons.clear();
		for (int i=0;i<actions.length;i++) {
			int index=i;
			var widget=new ButtonWidgetExtension(0,0,80,20,TextHelper.literal(""),button->{
				Runnable action=actions[index];
				if (action!=null) action.run();
			});
			buttons.add(widget);
			addChild(new ClickableWidget(widget));
		}
		thumbnails.clear();
		int cellWidth=width*2/(3*GRID), cellHeight=Math.min(90,Math.max(18,(getHeightMapped()-72)/GRID));
		for (int i=0;i<markers.length;i++) {
			int index=i;
			var thumb=new ButtonWidgetExtension(left+i%GRID*cellWidth,46+i/GRID*cellHeight,cellWidth-4,cellHeight-4,
					TextHelper.literal(""),button->choose(pageImages.get(index))) {
				@Override public void render(GraphicsHolder g,int mx,int my,float delta) {
					if (getVisibleMapped()) drawThumbnail(g,this,index,mx,my);
				}
			};
			thumbnails.add(thumb);
			addChild(new ClickableWidget(thumb));
		}
		slider(0,9,"Font","%",60,140,v->s.font=v);
		slider(1,2,"Boot time"," s",5,60,v->s.seconds=v);
		slider(2,3,"IPS","",0,3,v->s.ips=v);
		slider(3,4,"Brightness","%",10,100,v->s.brightness=v);
		String draft=nameField==null ? "" : nameField.getText2();
		nameField=new TextFieldWidgetExtension(left+3,71,width/2-8,16,48,TextCase.DEFAULT,"","Preset name");
		nameField.setText2(draft);
		addChild(new ClickableWidget(nameField));
		layout();
	}

	private void slider(int index,int cell,String label,String unit,int min,int max,IntConsumer change) {
		sliders[index]=new PassengerSlider(left+cell%2*(width/2+1),46+cell/2*22,width/2-2,label,unit,min,max,change);
		addChild(new ClickableWidget(sliders[index]));
	}

	private void button(int x,int y,int w,String name,Runnable action) {
		var widget=buttons.get(used);
		actions[used++]=action;
		IDrawing.setPositionAndWidth(widget,left+x,y,w);
		String title=name;
		while (title.length()>1 && GraphicsHolder.getTextWidth(title)>w-12) title=title.substring(0,title.length()-1);
		widget.setMessage2(new Text(TextHelper.literal(title.length()==name.length() ? title : title+"…").data));
		widget.setVisibleMapped(true);
		widget.setActiveMapped(action!=null);
	}

	private void option(int cell,String name,Runnable action) {
		button(cell%2*(width/2+1),46+cell/2*22,width/2-2,name,()->{action.run();layout();});
	}

	private static String on(boolean value) { return value ? "ON" : "OFF"; }

	private void layout() {
		used=0;
		pageImages=List.of();
		previewedPoster=null;
		for (var thumb:thumbnails) thumb.setVisibleMapped(false);
		for (var button:buttons) button.setVisibleMapped(false);
		for (var slider:sliders) slider.setVisibleMapped(false);
		nameField.setTextFieldFocused2(false);
		nameField.setVisibleMapped(false);
		Arrays.fill(actions,null);
		for (int i=0;i<TABS.length;i++) {
			int target=i;
			button(width*i/4,20,width/4-1,TABS[i],tab==i && picker.isEmpty() && !preview && size==null ? null : ()->{
				returnToScreens=false;
				tab=target;
				size=null;
				slotPage=0;
				status="";
				back();
			});
		}
		int footer=getHeightMapped()-24;
		if (preview || !picker.isEmpty()) {
			if (!scriptPicker() && !picker.equals(SCREENS)) button(0,footer,width/3,picker.equals(MEDIA) ? "Back to packs" : "Back",this::pickerBack);
			if (!picker.isEmpty()) choices(footer);
			else if (tab==0 && previewIds.size()>1) button(width*2/3,footer,width/3,"Next route",()->previewIndex=(previewIndex+1)%previewIds.size());
			else if (tab==1) button(width*2/3,footer,width/3,"Restart",()->bootTime=System.currentTimeMillis());
			return;
		}
		if (tab==0) {
			option(0,"Mode  "+MODES[s.mode.ordinal()],()->s.mode=PassengerSettings.Mode.values()[(s.mode.ordinal()+1)%MODES.length]);
			if (s.mode==PassengerSettings.Mode.IMAGE) {
				option(1,s.map.isEmpty() ? "Select PNG" : "PNG  "+s.map.substring(s.map.lastIndexOf('/')+1),()->pick(MAP,s.map));
				option(2,"Resize  "+s.mapSizing.label,()->s.mapSizing=s.mapSizing.next());
			} else if (s.mode!=PassengerSettings.Mode.OFF) {
				boolean automatic=s.mode==PassengerSettings.Mode.AUTO;
				option(1,"Panel  "+(s.scripted ? "Scripted" : s.digital ? "Digital" : "Paper"),s::cyclePanel);
				option(2,"Direction  "+(s.reverse ? "Left" : "Right"),()->s.reverse=!s.reverse);
				String count=s.routes.size()+"/4";
				button(width/2+1,68,width/2-2,automatic ? "Choose manually" : "Select routes ("+count+")",this::chooseRoutes);
				option(4,"Transfers  "+on(s.transfers),()->s.transfers=!s.transfers);
				option(5,"Badge  "+(!s.badges ? "Off" : s.roundBadge ? "Circle" : "Capsule"),()->{
					if (!s.badges) { s.badges=true; s.roundBadge=false; }
					else if (s.roundBadge) s.badges=false;
					else s.roundBadge=true;
				});
				option(6,"Labels  "+(s.alternating?"Alternate":s.labelsAbove?"Above":"Below"),()->{
					if (s.alternating) { s.alternating=false; s.labelsAbove=true; }
					else if (s.labelsAbove) s.labelsAbove=false;
					else s.alternating=true;
				});
				if (automatic) routeScriptButton(7);
				else if (s.routes.size()>1)
					option(7,"Rotate line order",()->Collections.rotate(s.routes,-1));
				else if (s.routes.size()==1) {
					long other=PassengerTextures.oppositeRoute(s.routes.get(0));
					if (other!=0) option(7,"Switch direction",()->s.routes.set(0,other));
				}
				sliders[0].show(s.font);
				if (!automatic && (s.scripted || !s.digital)) routeScriptButton(8);
				if (s.digital && !s.scripted) option(8,"Progress  "+on(s.progress),()->s.progress=!s.progress);
			}
		} else if (tab==1) {
			option(0,"Display  "+on(s.screen),()->s.screen=!s.screen);
			option(1,"Boot  "+on(s.boot),()->s.boot=!s.boot);
			sliders[1].show(s.seconds);
			sliders[2].show(s.ips);
			sliders[3].show(s.brightness);
			option(5,"System  "+s.bootStyle.label,()->{
				var styles=PassengerSettings.BootStyle.values();
				s.bootStyle=styles[(s.bootStyle.ordinal()+1)%styles.length];
			});
			String screenLabel=selectedScreens.isEmpty() ? "Screens  /  All"
					: selectedScreens.size()==1 ? "Screen  /  "+focusScreen.screenName()
					: "Screens  /  "+selectedScreens.size()+" selected";
			option(6,screenLabel,this::openScreens);
			if (s.bootStyle==PassengerSettings.BootStyle.WINDOWS_10)
				option(7,"Activation watermark  "+on(s.activation),()->s.activation=!s.activation);
			if (s.bootStyle==PassengerSettings.BootStyle.LINUX)
				option(7,"Bootloader  "+s.bootloader.label,()->s.bootloader=s.bootloader==PassengerSettings.Bootloader.GRUB ?
						PassengerSettings.Bootloader.SYSTEMD : PassengerSettings.Bootloader.GRUB);
			int columns=s.bootStyle.windows() ? 2 : 3;
			int w=width/columns;
			var commonPl=commonPlaylist();
			String plLabel=commonPl!=null ? "GIF playlist ("+commonPl.size()+")" : "GIF playlist (mixed)";
			String commonSc=commonScript();
			String scMark=commonSc==null ? " (~)" : commonSc.isEmpty() ? "" : " *";
			button(0,134,w-2,plLabel,()->{ pick(PACKS,""); layout(); });
			button(w,134,w-2,"Scripted multimedia"+scMark,()->{ pick(SCRIPTS,Objects.toString(commonSc,"")); layout(); });
			if (columns==3) button(2*w,134,w-2,"SDDM wallpaper",()->{ pick(WALL,s.wallpaper); layout(); });
		} else if (tab==2) {
			slots=PassengerSurfaces.slots(carIds());
			posterSlots(footer);
		} else {
			option(0,"Passenger info  "+on(s.enabled),()->s.enabled=!s.enabled);
			option(1,"Load preset",()->pick("presets",""));
			nameField.setVisibleMapped(true);
			option(3,"Save preset",this::savePreset);
		}
		button(0,footer,width/3-1,size==null ? "Cancel" : "Back",this::onClose2);
		if (tab<2) button(width/3,footer,width/3-1,"Preview",()->{
			preview=true;
			snapshot=PassengerSettings.decode(s.encode());
			if (tab==1) {
				snapshot=snapshot.forScreen(focusKey());
				previewScreen=focusScreen==null ? PassengerSurfaces.screens(carIds()).stream().findFirst().orElse(null) : focusScreen;
			}
			previewIndex=0;
			if (tab==0) previewCars=carIds();
			previewIds=switch (snapshot.mode) {
				case AUTO -> new ArrayList<>(depot.getRouteIds());
				case MANUAL -> snapshot.routes;
				default -> List.of();
			};
			bootTime=System.currentTimeMillis();
			layout();
		});
		button(width*2/3,footer,width/3,"Save",this::save);
	}

	private List<String> carIds() {
		var cars=new ArrayList<String>();
		for (var car:siding.getVehicleCars()) cars.add(car==null ? "" : Objects.toString(car.getVehicleId(),""));
		return cars;
	}

	private void chooseRoutes() {
		Map<Long,DashboardListItem> items=new LinkedHashMap<>();
		for (var route:MinecraftClientData.getDashboardInstance().routes)
			items.put(route.getId(),new DashboardListItem(route));
		for (var route:MinecraftClientData.getInstance().simplifiedRoutes)
			items.putIfAbsent(route.getId(),new DashboardListItem(route.getId(),route.getName(),route.getColor()));
		LongArrayList ids=new LongArrayList() {
			@Override public boolean add(long id) {
				return size()<4 && !contains(id) && super.add(id);
			}
		};
		for (long id:s.routes) if (items.containsKey(id)) ids.add(id);
		var selector=new DashboardListSelectorScreen(()->{
			s.routes=new ArrayList<>(ids);
			if (!ids.isEmpty()) s.mode=PassengerSettings.Mode.MANUAL;
			layout();
		},new ObjectImmutableList<>(items.values()),ids,false,false,this);
		MinecraftClient.getInstance().openScreen(new Screen(selector));
	}

	private void savePreset() {
		String name=nameField.getText2().strip();
		try {
			if (!presets.save(name,s,name.equals(overwrite))) {
				overwrite=name;
				status="Already exists. Press Save preset again to replace.";
				return;
			}
			status="Preset saved";
		} catch (IOException e) {
			status="Enter a valid name or check the config folder";
		}
		overwrite="";
	}

	private void save() {
		var dashboard=MinecraftClientData.getDashboardInstance();
		Depot current=dashboard.depotIdMap.get(depot.getId());
		if (current==null) current=depot;
		PassengerData.of(current).save(s);
		InitClient.REGISTRY_CLIENT.sendPacketToServer(new PacketUpdateData(new UpdateDataRequest(dashboard).addDepot(current)));
		super.onClose2();
	}

	private void pick(String folder,String image) {
		picker=folder;
		selected=image;
		page=0;
		status="";
	}

	private void pickerBack() {
		if (picker.equals(MEDIA)) {
			pick(PACKS,"");
			page=packPage;
			layout();
		} else back();
	}

	private void back() {
		preview=false;
		if (returnToScreens) {
			returnToScreens=false;
			openScreens();
			layout();
			return;
		}
		picker="";
		previewScreen=null;
		screenSlots=List.of();
		screenPages=List.of();
		confirmReset=false;
		selected="";
		targets=List.of();
		if (tab!=3) status="";
		overwrite="";
		layout();
	}

	private String poster(Slot frame) { return s.posters.getOrDefault(frame.key(),s.poster); }

	private String commonPoster(List<Slot> frames) {
		String first=poster(frames.get(0));
		return frames.stream().allMatch(frame->first.equals(poster(frame))) ? first : null;
	}

	private String posterLabel(List<Slot> frames) {
		String common=commonPoster(frames);
		return common==null ? "Mixed" : common.isEmpty() ? "Empty" : common.substring(common.lastIndexOf('/')+1);
	}

	private void pickPosters(List<Slot> frames) {
		targets=frames;
		posterIndex=0;
		pick(POSTERS,Objects.toString(commonPoster(frames),""));
		layout();
	}

	private void assignPoster(String id) {
		selected=id;
		for (Slot target:targets) s.posters.put(target.key(),id);
	}

	private void sizingButton(List<Slot> frames,int x,int y,int w,String label) {
		Sizing first=s.sizing(frames.get(0).key());
		boolean mixed=frames.stream().anyMatch(frame->s.sizing(frame.key())!=first);
		String mode=mixed ? "Mixed" : first.label;
		button(x,y,w,label+"  "+mode,()->{
			Sizing next=mixed ? Sizing.FIT : first.next();
			s.setSizing(frames,next);
			layout();
		});
	}

	private void posterSlots(int footer) {
		var groups=SurfaceLayout.bySize(slots);
		if (size!=null && !groups.containsKey(size)) size=null;
		if (slots.isEmpty()) return;
		boolean grouped=size==null;
		var sizes=new ArrayList<>(groups.keySet());
		List<Slot> frames=grouped ? slots : groups.get(size);
		int top=grouped ? 94 : 46;
		if (grouped) {
			var assets=PassengerSurfaces.assets(POSTERS);
			int pool=s.availablePosters(assets).size();
			button(0,46,width/2-2,"Randomize all ("+slots.size()+")",pool==0 ? null : ()->{
				s.randomizePosters(slots,assets,java.util.concurrent.ThreadLocalRandom.current());
				status="Randomized "+slots.size()+" panels. Save to apply.";
				layout();
			});
			option(1,"Image pool ("+pool+"/"+assets.size()+")",()->pick(POOL,""));
			sizingButton(slots,0,68,width,"Resize all");
		}
		int total=grouped ? sizes.size() : frames.size();
		int rows=Math.max(1,Math.min(grouped ? 6 : 12,(footer-top-24)/22));
		pages=Math.max(1,(total+rows-1)/rows);
		slotPage=Math.min(slotPage,pages-1);
		for (int i=slotPage*rows;i<Math.min(total,(slotPage+1)*rows);i++) {
			int y=top+i%rows*22;
			if (grouped) {
				var key=sizes.get(i);
				var group=groups.get(key);
				button(0,y,width*2/3-2,key+"   ·   "+group.size()+" panels   ·   "+posterLabel(group),()->pickPosters(group));
				button(width*2/3,y,width/3,"Individual",()->{
					size=key;
					status="";
					slotPage=0;
					layout();
				});
			} else {
				Slot frame=frames.get(i);
				var target=List.of(frame);
				button(0,y,width,frame.label()+"   ·   "+posterLabel(target),()->pickPosters(target));
			}
		}
		if (pages>1) {
			button(0,footer-23,width/2-1,"< "+(slotPage+1)+" / "+pages,slotPage==0 ? null : ()->{slotPage--;layout();});
			button(width/2+1,footer-23,width/2-1,">",slotPage+1>=pages ? null : ()->{slotPage++;layout();});
		}
	}

	private void routeScriptButton(int cell) {
		String label=s.scripted && !s.routeScript.isEmpty() ? "Route script  /  "+s.routeScript.substring(s.routeScript.lastIndexOf('/')+1) : "Select route script";
		option(cell,label,()->pick(ROUTE_SCRIPTS,s.routeScript));
	}

	private void selectScript(String id) {
		if (picker.equals(ROUTE_SCRIPTS)) {
			s.routeScript=id;
			s.digital=true;
			s.scripted=!id.isEmpty();
		} else s.setScript(targetKeys(),id);
		layout();
	}

	private void scriptChoices(int footer) {
		boolean route=picker.equals(ROUTE_SCRIPTS);
		String common=route ? s.routeScript : commonScript();
		boolean mixed=!route && common==null;
		String selection=common==null ? "" : common;
		boolean canClear=route ? !selection.isEmpty() : anyScriptNonEmpty();
		var ids=PassengerSurfaces.assets(picker);
		var script=PassengerSurfaces.script(selection);
		button(0,46,width/2-2,"Back",this::back);
		button(width/2+1,46,width/2-2,"Clear selection",!canClear ? null : ()->selectScript(""));
		status=ids.isEmpty() ? "No .js files in "+picker+"/" :
				mixed ? "Mixed scripts across "+selectedScreens.size()+" selected screens" :
				script==null ? (selection.isEmpty() ? "" : "Missing script") :
				script.error()!=null ? script.error() : "";
		int rows=Math.max(1,Math.min(14,(footer-88)/22));
		pages=Math.max(1,(ids.size()+rows-1)/rows);
		page=Math.min(page,pages-1);
		for (int i=page*rows;i<Math.min(ids.size(),(page+1)*rows);i++) {
			String id=ids.get(i);
			String name=id.replace(":"+picker+"/"," / ");
			String prefix;
			if (!mixed) prefix=id.equals(selection) ? "[x] " : "";
			else {
				boolean any=false;
				for (String k:targetKeys()) if (id.equals(s.script(k))) { any=true; break; }
				prefix=any ? "[~] " : "";
			}
			button(0,68+i%rows*22,width,prefix+name,()->selectScript(id));
		}
		if (pages>1) pageButtons(footer);
	}

	private void openScreens() {
		pick(SCREENS,"");
		screenSlots=PassengerSurfaces.screens(carIds());
		selectedScreens.retainAll(screenSlots);
		if (focusScreen!=null && !selectedScreens.contains(focusScreen)) focusScreen=lastSelectedScreen();
		syncScreenPage=true;
		refreshScreenPreview();
	}

	private Slot lastSelectedScreen() {
		Slot last=null;
		for (Slot slot:selectedScreens) last=slot;
		return last;
	}

	private void refreshScreenPreview() {
		confirmReset=false;
		previewScreen=focusScreen==null ? screenSlots.stream().findFirst().orElse(null) : focusScreen;
		snapshot=s.forScreen(focusKey());
		// Jump directly to content. The full Preview button still starts at power-on.
		bootTime=System.currentTimeMillis()-(snapshot.boot ? snapshot.seconds*1000L : 0)-PassengerDisplay.LOGIN_MILLIS-200;
	}

	private void toggleScreen(Slot screen) {
		if (selectedScreens.remove(screen)) {
			if (screen.equals(focusScreen)) focusScreen=lastSelectedScreen();
		} else {
			selectedScreens.add(screen);
			focusScreen=screen;
		}
		refreshScreenPreview();
	}

	private void toggleCarScreens(int carIndex,List<Slot> pageSlots) {
		List<Slot> carSlots=new ArrayList<>();
		for (Slot slot:screenSlots) if (slot.car()==carIndex) carSlots.add(slot);
		if (carSlots.isEmpty()) return;
		boolean allSelected=selectedScreens.containsAll(carSlots);
		if (allSelected) {
			selectedScreens.removeAll(carSlots);
			if (focusScreen!=null && !selectedScreens.contains(focusScreen)) focusScreen=lastSelectedScreen();
		} else {
			selectedScreens.addAll(carSlots);
			focusScreen=pageSlots.get(0);
		}
		refreshScreenPreview();
	}

	private void screenChoices(int footer) {
		screenColumn=width*2/5;
		int perPage=Math.min(5,Math.max(1,(footer-112)/22));
		var groups=new LinkedHashMap<Integer,List<Slot>>();
		for (Slot screen:screenSlots) groups.computeIfAbsent(screen.car(),unused->new ArrayList<>()).add(screen);
		List<List<Slot>> cars=new ArrayList<>();
		for (var car:groups.values()) {
			car.sort(Comparator.comparing(Slot::position));
			for (int i=0;i<car.size();i+=perPage*2) cars.add(car.subList(i,Math.min(i+perPage*2,car.size())));
		}
		screenPages=cars;
		pages=Math.max(1,cars.size());
		page=Math.min(page,pages-1);
		if (syncScreenPage) {
			syncScreenPage=false;
			if (focusScreen!=null) for (int i=0;i<cars.size();i++) if (cars.get(i).contains(focusScreen)) page=i;
		}
		int col=screenColumn-6;
		button(0,46,col,"All screens",selectedScreens.isEmpty() ? null : ()->{
			selectedScreens.clear();
			focusScreen=null;
			refreshScreenPreview();
			layout();
		});
		if (!cars.isEmpty()) {
			var car=cars.get(page);
			int carIndex=car.get(0).car();
			int carTotal=groups.get(carIndex).size();
			int carSel=0;
			for (Slot sc:groups.get(carIndex)) if (selectedScreens.contains(sc)) carSel++;
			if (focusScreen==null) previewScreen=car.get(0);
			button(0,68,23,"<",page==0 ? null : ()->{
				page--;
				if (focusScreen==null) previewScreen=cars.get(page).get(0);
				layout();
			});
			String carLabel="Car "+(carIndex+1)+(carSel>0 ? " ("+carSel+"/"+carTotal+")" : "");
			button(24,68,col-48,carLabel,()->{ toggleCarScreens(carIndex,car); layout(); });
			button(col-23,68,23,">",page+1>=pages ? null : ()->{
				page++;
				if (focusScreen==null) previewScreen=cars.get(page).get(0);
				layout();
			});
			int rows=(car.size()+1)/2;
			for (int i=0;i<car.size();i++) {
				Slot screen=car.get(i);
				boolean sel=selectedScreens.contains(screen);
				String label=(sel ? "[x] " : "")+screen.position()+(s.screens.containsKey(screen.key()) ? " *" : "");
				button(i/rows*(col/2),90+i%rows*22,col/2-1,label,()->{ toggleScreen(screen); layout(); });
			}
		}
		button(0,footer,col,"Back",this::back);
		int cell=(width-screenColumn)/3;
		if (selectedScreens.isEmpty()) {
			button(0,footer-22,col,confirmReset ? "Confirm reset" : "Reset overrides",s.screens.isEmpty() ? null : ()->{
				if (confirmReset) { s.screens.clear(); refreshScreenPreview(); }
				else confirmReset=true;
				layout();
			});
		} else button(0,footer-22,col,"Use shared content",!anySelectedCustom() ? null : ()->{
			s.resetScreens(targetKeys());
			refreshScreenPreview();
			layout();
		});
		button(screenColumn,footer,cell-1,"GIF playlist",()->{
			returnToScreens=true;
			pick(PACKS,"");
			layout();
		});
		button(screenColumn+cell,footer,cell-1,"Script",()->{
			returnToScreens=true;
			pick(SCRIPTS,Objects.toString(commonScript(),""));
			layout();
		});
		button(screenColumn+cell*2,footer,cell,"Preview",()->{
			returnToScreens=true;
			picker="";
			preview=true;
			layout();
		});
	}

	private static String packName(String id) {
		return id.replaceFirst("^file/","").replaceFirst("(?i)[.]zip$","");
	}

	private void packChoices(int footer) {
		var packs=new ArrayList<>(PassengerSurfaces.gifPacks().entrySet());
		int rows=Math.max(1,Math.min(14,(footer-70)/22));
		pages=Math.max(1,(packs.size()+rows-1)/rows);
		page=Math.min(page,pages-1);
		var keys=targetKeys();
		if (packs.isEmpty()) status="No GIFs found";
		for (int i=page*rows;i<Math.min((page+1)*rows,packs.size());i++) {
			var pack=packs.get(i);
			long allCount=0, anyCount=0;
			for (String item:pack.getValue()) {
				int hits=0;
				for (String k:keys) if (s.playlist(k).contains(item)) hits++;
				if (hits==keys.size()) allCount++;
				if (hits>0) anyCount++;
			}
			String countLabel=allCount==anyCount ? allCount+"/"+pack.getValue().size()
					: allCount+"~"+anyCount+"/"+pack.getValue().size();
			String label=packName(pack.getKey())+"   ("+countLabel+")";
			button(0,46+i%rows*22,width,label,()->{
				mediaPack=pack.getKey();
				packPage=page;
				pick(MEDIA,"");
				layout();
			});
		}
		button(width*2/3,footer-23,width/3,"Clear playlist",!anyPlaylistNonEmpty() ? null : ()->{
			s.clearPlaylists(keys);
			layout();
		});
		if (pages>1) pageButtons(footer);
	}

	private void choices(int footer) {
		if (picker.equals(PACKS)) { packChoices(footer); return; }
		if (scriptPicker()) { scriptChoices(footer); return; }
		if (picker.equals(SCREENS)) { screenChoices(footer); return; }
		boolean loading=picker.equals("presets"), pool=picker.equals(POOL);
		String folder=pool ? POSTERS : picker;
		List<String> entries;
		try {
			entries=loading ? presets.names() : picker.equals(MEDIA)
					? PassengerSurfaces.gifPacks().getOrDefault(mediaPack,List.of()) : PassengerSurfaces.assets(folder);
		} catch (IOException e) { entries=List.of(); status="Cannot read presets"; }
		int rows=loading ? Math.min(14,Math.max(1,(footer-52)/22)) : thumbnails.size();
		pages=Math.max(1,(entries.size()+rows-1)/rows);
		page=Math.min(page,pages-1);
		var visible=entries.subList(page*rows,Math.min((page+1)*rows,entries.size()));
		if (!loading) pageImages=visible;
		for (int i=0;i<visible.size();i++) {
			String item=visible.get(i);
			if (loading) button(0,46+i*22,width,item,()->choose(item));
			else {
				var thumb=thumbnails.get(i);
				markers[i]=marker(item);
				thumb.setVisibleMapped(true);
				thumb.setMessage2(new Text(TextHelper.literal(item.substring(item.lastIndexOf('/')+1)).data));
			}
		}
		if (entries.isEmpty() && status.isEmpty()) status=loading ? "No saved presets" : picker.equals(MEDIA) ? "No GIFs found" : "No images found";
		if (!targets.isEmpty()) {
			if (targets.size()>1) {
				int x=width*2/3+4,w=width/3-5;
				button(x,46,22,"<",posterIndex==0 ? null : ()->{posterIndex--; layout();});
				button(x+23,46,w-46,(posterIndex+1)+" / "+targets.size(),null);
				button(x+w-22,46,22,">",posterIndex+1>=targets.size() ? null : ()->{posterIndex++; layout();});
			}
			sizingButton(targets,width*2/3+4,footer-46,width/3-5,"Resize");
			button(width*2/3+4,footer-24,width/3-5,"Clear",()->{
				assignPoster("");
				layout();
			});
		}
		if (pool) {
			button(width*2/3+4,footer-46,width/3-5,"Select all",()->{s.posterPool=null;layout();});
			button(width*2/3+4,footer-24,width/3-5,"Select none",()->{s.posterPool=new LinkedHashSet<>();layout();});
		}
		if (picker.equals(MEDIA) || picker.equals(WALL)) {
			boolean gif=picker.equals(MEDIA);
			button(width*2/3+4,footer-24,width/3-5,gif ? "Clear playlist" : "Default wallpaper",()->{
				if (gif) s.clearPlaylists(targetKeys());
				else s.wallpaper="";
				selected="";
				layout();
			});
		}
		pageButtons(footer);
	}

	private void pageButtons(int footer) {
		button(width/3+2,footer,width/3-3,"< "+(page+1)+" / "+pages,page==0 ? null : ()->{page--;layout();});
		button(width*2/3,footer,width/3,">",page+1>=pages ? null : ()->{page++;layout();});
	}

	private void choose(String item) {
		if (picker.equals("presets")) {
			try {
				s=presets.load(item);
				selectedScreens.clear();
				focusScreen=null;
				nameField.setText2(item);
				status="Preset loaded. Save to apply to this depot.";
			} catch (IOException e) { status="Cannot load preset"; }
			back();
			return;
		}
		selected=item;
		switch (picker) {
			case MEDIA -> s.toggleMedia(targetKeys(),item);
			case WALL -> s.wallpaper=item;
			case POSTERS -> assignPoster(item);
			case POOL -> {
				if (s.posterPool==null) s.posterPool=new LinkedHashSet<>(PassengerSurfaces.assets(POSTERS));
				if (!s.posterPool.remove(item)) s.posterPool.add(item);
			}
			case MAP -> { s.map=item; s.mode=PassengerSettings.Mode.IMAGE; }
		}
		layout();
	}

	@Override public void onClose2() {
		if (preview || !picker.isEmpty()) pickerBack();
		else if (size!=null) { size=null; slotPage=0; layout(); }
		else super.onClose2();
	}

	@Override public boolean mouseScrolled2(double x,double y,double amount) {
		if (picker.isEmpty() && tab!=2) return super.mouseScrolled2(x,y,amount);
		int delta=amount>0 ? -1 : 1;
		if (picker.equals(SCREENS)) {
			int next=Math.max(0,Math.min(pages-1,page+delta));
			if (page!=next) {
				page=next;
				if (focusScreen==null && !screenPages.isEmpty()) previewScreen=screenPages.get(page).get(0);
			}
		} else if (picker.isEmpty()) slotPage=Math.max(0,Math.min(pages-1,slotPage+delta));
		else page=Math.max(0,Math.min(pages-1,page+delta));
		layout();
		return true;
	}

	@Override public void tick2() {
		super.tick2();
		if (nameField!=null && nameField.getVisibleMapped()) nameField.tick2();
	}

	@Override public void render(GraphicsHolder g,int x,int y,float delta) {
		renderBackground(g);
		int center=getWidthMapped()/2;
		Slot slot=targets.isEmpty() ? null : targets.get(posterIndex);
		String title=picker.equals(POOL) ? "Image pool" : size!=null ? size+"   ·   Individual panels" : "Passenger Information";
		String targetSuffix=selectedScreens.size()>1 ? "   ·   "+selectedScreens.size()+" screens" : "";
		if (picker.equals(SCREENS)) title=selectedScreens.size()>1 ? "Choose screens ("+selectedScreens.size()+" selected)" : "Choose screens";
		if (picker.equals(PACKS)) title="GIF playlist   /   Resource packs"+targetSuffix;
		if (picker.equals(MEDIA)) {
			var commonPl=commonPlaylist();
			String plInfo=commonPl!=null ? commonPl.size()+" GIFs selected" : "Mixed GIFs";
			title=packName(mediaPack)+"   /   "+plInfo+targetSuffix;
		}
		if (scriptPicker()) title=(picker.equals(ROUTE_SCRIPTS) ? "Route script" : "Multimedia script"+targetSuffix);
		if (slot!=null) title=targets.size()==1 ? slot.label() : slot.size()+"   ·   All "+targets.size()+" panels";
		while (title.length()>1 && GraphicsHolder.getTextWidth(title)>width) title=title.substring(0,title.length()-1);
		g.drawCenteredText(title,center,6,-1);
		int h=getHeightMapped()-78;
		if (preview) {
			long id=previewIds.isEmpty() ? 0 : previewIds.get(previewIndex);
			if (tab==0) {
				var format=PassengerSurfaces.previewFormat(previewCars);
				draw(g,PassengerTextures.map(snapshot,id,0,"",format),center,45+h/2,getWidthMapped()-16,h,format.ratio(),UV.FULL);
				var script=PassengerTextures.routeOverlay(snapshot,0,bootTime,null,id);
				if (script!=null) draw(g,script,center,45+h/2,getWidthMapped()-16,h,format.ratio(),UV.FULL);
			} else drawScreen(g,center,45+h/2,getWidthMapped()-16,h);
		} else if (picker.equals(SCREENS)) {
			int footer=getHeightMapped()-24;
			int cx=left+(width+screenColumn)/2;
			String name;
			if (selectedScreens.isEmpty()) name="All screens";
			else if (selectedScreens.size()==1) name=focusScreen.screenName()+(s.screens.containsKey(focusKey()) ? "  /  Custom" : "  /  Shared");
			else name=selectedScreens.size()+" screens"+(allSelectedCustom() ? "  /  Custom" : anySelectedCustom() ? "  /  Mixed" : "  /  Shared");
			g.drawCenteredText(name,cx,48,-1);
			int available=footer-79;
			drawScreen(g,cx,60+available/2,width-screenColumn,available);
			var commonPl=commonPlaylist();
			String commonSc=commonScript();
			String gifText=commonPl!=null ? commonPl.size()+" GIFs" : "Mixed GIFs";
			String scText=commonSc==null ? "  /  Mixed scripts" : commonSc.isEmpty() ? "" : "  /  "+commonSc.substring(commonSc.lastIndexOf('/')+1);
			String summary=gifText+scText;
			if (screenSlots.isEmpty()) summary="No physical screens";
			int space=width-screenColumn-4;
			while (summary.length()>1 && GraphicsHolder.getTextWidth(summary)>space) summary=summary.substring(0,summary.length()-1);
			g.drawCenteredText(summary,cx,footer-14,-1);
		} else if (scriptPicker()) {
			if (!status.isEmpty()) g.drawCenteredText(status,center,getHeightMapped()-40,-1);
		} else if (!picker.isEmpty()) {
			if (!status.isEmpty()) g.drawCenteredText(status,center,65,-1);
			galleryTime=System.currentTimeMillis();
			String focus=slot==null ? selected : poster(slot);
			for (int i=0;i<pageImages.size();i++) {
				if (thumbnails.get(i).isMouseOver2(x,y)) { focus=pageImages.get(i); break; }
			}
			if (slot!=null) {
				if (!focus.equals(previewedPoster)) {
					previewedPoster=focus;
					posterPreview=PassengerSurfaces.preview(slot,focus,s.sizing(slot.key()));
				}
				int top=targets.size()>1 ? 70 : 46;
				int available=Math.max(1,getHeightMapped()-top-74);
				double scale=Math.min((width/3.0-8)/slot.width(),(double)available/slot.height());
				double w=slot.width()*scale, height=slot.height()*scale;
				double cx=left+width*5/6.0,cy=top+available/2.0;
				double zoom=drawCabin(g,slot,cx,cy,w,height);
				w*=zoom;
				height*=zoom;
				double x0=cx-w/2, y0=cy-height/2;
				for (var tile:posterPreview) {
					UV rect=tile.bounds();
					drawRegion(g,tile.texture(),x0+rect.u1()*w,y0+rect.v1()*height,
							x0+rect.u2()*w,y0+rect.v2()*height,tile.source());
				}
			} else if (!focus.isEmpty()) {
				int available=h-(picker.equals(POOL) ? 46 : picker.equals(MEDIA) || picker.equals(WALL) ? 24 : 0);
				drawAsset(g,focus,left+width*5/6,45+available/2,width/3-8,available);
			}
		} else if (tab==2 && slots.isEmpty()) {
			g.drawCenteredText("No poster frames on this train",center,70,-1);
		} else if (tab==2 && pages==1 && !status.isEmpty()) {
			g.drawCenteredText(status,center,getHeightMapped()-41,-1);
		} else if (tab==3) {
			g.drawCenteredText(status.isEmpty() ? "Settings apply to all trains in this depot." : status,center,104,-1);
		}
		super.render(g,x,y,delta);
	}

	private double drawCabin(GraphicsHolder g,Slot slot,double cx,double cy,double w,double h) {
		var cabin=PassengerSurfaces.cabin(slot);
		if (cabin==null) return 1;
		drawRegion(g,cabin,cx-w/2,cy-h/2,cx+w/2,cy+h/2,UV.FULL);
		return CabinPreview.SCREEN_SCALE;
	}

	private void drawScreen(GraphicsHolder g,int cx,int cy,int maxWidth,int maxHeight) {
		var layers=PassengerTextures.display(snapshot,bootTime);
		double w=Math.min(maxWidth,Math.max(1,maxHeight)*16.0/9)/2,h=w*9/16;
		double zoom=drawCabin(g,previewScreen,cx,cy,2*w,2*h);
		w*=zoom;
		h*=zoom;
		drawRegion(g,layers.base(),cx-w,cy-h,cx+w,cy+h,UV.FULL);
		if (layers.script()!=null) drawRegion(g,layers.script(),cx-w,cy-h,cx+w,cy+h,UV.FULL);
		var mark=PassengerDisplay.WATERMARK;
		if (layers.watermark()!=null) drawRegion(g,layers.watermark(),cx-w+2*w*mark.u1(),cy-h+2*h*mark.v1(),cx+w,cy+h,UV.FULL);
	}

	private String marker(String item) {
		if (picker.equals(MEDIA)) {
			var keys=targetKeys();
			int hits=0, order=-2;
			for (String key:keys) {
				int idx=s.playlist(key).indexOf(item);
				if (idx>=0) {
					hits++;
					if (order==-2) order=idx;
					else if (order!=idx) order=-1;
				}
			}
			if (hits==0) return "";
			if (hits<keys.size()) return "~";
			return order>=0 ? Integer.toString(order+1) : "✓";
		}
		boolean checked=switch (picker) {
			case POOL -> s.posterPool==null || s.posterPool.contains(item);
			default -> item.equals(selected);
		};
		return checked ? "✓" : "";
	}

	private void drawThumbnail(GraphicsHolder g,ButtonWidgetExtension thumb,int index,int mx,int my) {
		String item=pageImages.get(index);
		boolean hover=thumb.isMouseOver2(mx,my) || thumb.isFocused2();
		String mark=markers[index];
		boolean checked=!mark.isEmpty();
		boolean partial=mark.equals("~");
		int x=thumb.getX2(), y=thumb.getY2(), w=thumb.getWidth2(), h=thumb.getHeight2();
		GuiDrawing d=new GuiDrawing(g);
		d.beginDrawingRectangle();
		d.drawRectangle(x,y,x+w,y+h,hover ? -1 : partial ? 0xffd9a73a : checked ? 0xff75db72 : 0xff686868);
		d.drawRectangle(x+2,y+2,x+w-2,y+h-2,0xff181818);
		d.finishDrawingRectangle();
		drawAsset(g,item,x+w/2,y+h/2,w-6,h-6);
		if (checked) {
			int labelWidth=GraphicsHolder.getTextWidth(mark)+6;
			d.beginDrawingRectangle();
			d.drawRectangle(x+2,y+2,x+2+labelWidth,y+15,partial ? 0xff805a10 : 0xff206532);
			d.finishDrawingRectangle();
			g.drawCenteredText(mark,x+2+labelWidth/2,y+4,-1);
		}
	}

	private void drawAsset(GraphicsHolder g,String item,int x,int y,int w,int h) {
		Identifier id=item.endsWith(".gif") ? PassengerTextures.media(item,galleryTime,s,-2) : PassengerSurfaces.asset(item);
		if (id==null) g.drawCenteredText("…",x,y-4,-1);
		else draw(g,id,x,y,w,h,PassengerSurfaces.assetRatio(item),UV.FULL);
	}

	private void draw(GraphicsHolder g,Identifier id,int x,int y,int maxWidth,int maxHeight,double ratio,UV uv) {
		int w=Math.min(maxWidth,(int)(maxHeight*ratio)), h=(int)(w/ratio);
		drawRegion(g,id,x-w/2,y-h/2,x+w/2,y+h/2,uv);
	}

	private void drawRegion(GraphicsHolder g,Identifier id,double x1,double y1,double x2,double y2,UV uv) {
		GuiDrawing d=new GuiDrawing(g);
		d.beginDrawingTexture(id);
		d.drawTexture(x1,y1,x2,y2,uv.u1(),uv.v1(),uv.u2(),uv.v2());
		d.finishDrawingTexture();
	}

	@Override public boolean isPauseScreen2() { return false; }
}
