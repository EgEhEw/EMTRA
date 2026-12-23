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
	private final String[] markers=new String[6];
	private String previewedPoster;
	private long galleryTime;
	private List<Long> previewIds=List.of();
	private int previewIndex;
	private List<String> previewCars=List.of();
	private final Runnable[] actions=new Runnable[24];
	private final PassengerSlider[] sliders=new PassengerSlider[4];
	private TextFieldWidgetExtension nameField;
	private int tab, used, left, width, page, pages, slotPage;
	private static final String SCREENS="screens", SCRIPTS=MultimediaScript.FOLDER, ROUTE_SCRIPTS=MultimediaScript.ROUTES;
	private Slot targetScreen;
	private List<Slot> screenSlots=List.of();
	private List<List<Slot>> screenPages=List.of();
	private Slot previewScreen;
	private int screenColumn;
	private boolean confirmReset,returnToScreens;
	private boolean scriptPicker() { return picker.equals(SCRIPTS) || picker.equals(ROUTE_SCRIPTS); }
	private String targetKey() { return targetScreen==null ? "" : targetScreen.key(); }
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
		int cellWidth=width*2/9, cellHeight=Math.min(90,Math.max(24,(getHeightMapped()-72)/2));
		for (int i=0;i<markers.length;i++) {
			int index=i;
			var thumb=new ButtonWidgetExtension(left+i%3*cellWidth,46+i/3*cellHeight,cellWidth-4,cellHeight-4,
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
			if (!scriptPicker() && !picker.equals(SCREENS)) button(0,footer,width/3,"Back",this::back);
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
			String key=targetKey();
			option(6,targetScreen==null ? "Screens  /  All" : "Screen  /  "+targetScreen.screenName(),this::openScreens);
			if (s.bootStyle==PassengerSettings.BootStyle.WINDOWS_10)
				option(7,"Activation watermark  "+on(s.activation),()->s.activation=!s.activation);
			if (s.bootStyle==PassengerSettings.BootStyle.LINUX)
				option(7,"Bootloader  "+s.bootloader.label,()->s.bootloader=s.bootloader==PassengerSettings.Bootloader.GRUB ?
						PassengerSettings.Bootloader.SYSTEMD : PassengerSettings.Bootloader.GRUB);
			int columns=s.bootStyle.windows() ? 2 : 3;
			int w=width/columns;
			button(0,134,w-2,"GIF playlist ("+s.playlist(key).size()+")",()->{ pick(MEDIA,""); layout(); });
			button(w,134,w-2,"Scripted multimedia"+(s.script(key).isEmpty() ? "" : " *"),()->{ pick(SCRIPTS,s.script(key)); layout(); });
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
				snapshot=snapshot.forScreen(targetKey());
				previewScreen=targetScreen==null ? PassengerSurfaces.screens(carIds()).stream().findFirst().orElse(null) : targetScreen;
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
		} else s.setScript(targetKey(),id);
		layout();
	}

	private void scriptChoices(int footer) {
		boolean route=picker.equals(ROUTE_SCRIPTS);
		String selection=route ? s.routeScript : s.script(targetKey());
		var ids=PassengerSurfaces.assets(picker);
		var script=PassengerSurfaces.script(selection);
		button(0,46,width/2-2,"Back",this::back);
		button(width/2+1,46,width/2-2,"Clear selection",selection.isEmpty() ? null : ()->selectScript(""));
		status=ids.isEmpty() ? "No .js files in "+picker+"/" :
				script==null ? (selection.isEmpty() ? "" : "Missing script") :
				script.error()!=null ? script.error() : "";
		int rows=Math.max(1,Math.min(14,(footer-88)/22));
		pages=Math.max(1,(ids.size()+rows-1)/rows);
		page=Math.min(page,pages-1);
		for (int i=page*rows;i<Math.min(ids.size(),(page+1)*rows);i++) {
			String id=ids.get(i);
			String name=id.replace(":"+picker+"/"," / ");
			button(0,68+i%rows*22,width,(id.equals(selection) ? "[x] " : "")+name,()->selectScript(id));
		}
		if (pages>1) pageButtons(footer);
	}

	private void openScreens() {
		pick(SCREENS,"");
		screenSlots=PassengerSurfaces.screens(carIds());
		focusScreen(targetScreen);
	}

	private void focusScreen(Slot screen) {
		targetScreen=screen;
		confirmReset=false;
		previewScreen=screen==null ? screenSlots.stream().findFirst().orElse(null) : screen;
		snapshot=s.forScreen(targetKey());
		// Jump directly to content. The full Preview button still starts at power-on.
		bootTime=System.currentTimeMillis()-(snapshot.boot ? snapshot.seconds*1000L : 0)-PassengerDisplay.LOGIN_MILLIS-200;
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
		if (targetScreen!=null) for (int i=0;i<cars.size();i++) if (cars.get(i).contains(targetScreen)) page=i;
		int col=screenColumn-6;
		button(0,46,col,"All screens",targetScreen==null ? null : ()->{ focusScreen(null); layout(); });
		if (!cars.isEmpty()) {
			var car=cars.get(page);
			if (targetScreen==null) previewScreen=car.get(0);
			button(0,68,23,"<",page==0 ? null : ()->{focusScreen(cars.get(--page).get(0)); layout();});
			button(24,68,col-48,"Car "+(car.get(0).car()+1),null);
			button(col-23,68,23,">",page+1>=pages ? null : ()->{focusScreen(cars.get(++page).get(0)); layout();});
			int rows=(car.size()+1)/2;
			for (int i=0;i<car.size();i++) {
				Slot screen=car.get(i);
				button(i/rows*(col/2),90+i%rows*22,col/2-1,screen.position()+(s.screens.containsKey(screen.key()) ? " *" : ""),
						screen.equals(targetScreen) ? null : ()->{focusScreen(screen); layout();});
			}
		}
		button(0,footer,col,"Back",this::back);
		String key=targetKey();
		int cell=(width-screenColumn)/3;
		if (targetScreen==null) {
			button(0,footer-22,col,confirmReset ? "Confirm reset" : "Reset overrides",s.screens.isEmpty() ? null : ()->{
				if (confirmReset) { s.screens.clear(); focusScreen(null); }
				else confirmReset=true;
				layout();
			});
		} else button(0,footer-22,col,"Use shared content",!s.screens.containsKey(key) ? null : ()->{
			s.screens.remove(key); focusScreen(targetScreen); layout();
		});
		button(screenColumn,footer,cell-1,"GIF playlist",()->{
			returnToScreens=true;
			pick(MEDIA,"");
			layout();
		});
		button(screenColumn+cell,footer,cell-1,"Script",()->{
			returnToScreens=true;
			pick(SCRIPTS,s.script(key));
			layout();
		});
		button(screenColumn+cell*2,footer,cell,"Preview",()->{
			returnToScreens=true;
			picker="";
			preview=true;
			layout();
		});
	}

	private void choices(int footer) {
		if (scriptPicker()) { scriptChoices(footer); return; }
		if (picker.equals(SCREENS)) { screenChoices(footer); return; }
		boolean loading=picker.equals("presets"), pool=picker.equals(POOL);
		String folder=pool ? POSTERS : picker;
		List<String> entries;
		try {
			entries=loading ? presets.names() : PassengerSurfaces.assets(folder);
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
				if (gif) s.editPlaylist(targetKey()).clear();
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
				targetScreen=null;
				nameField.setText2(item);
				status="Preset loaded. Save to apply to this depot.";
			} catch (IOException e) { status="Cannot load preset"; }
			back();
			return;
		}
		selected=item;
		switch (picker) {
			case MEDIA -> { var list=s.editPlaylist(targetKey()); if (!list.remove(item)) list.add(item); }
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
		if (preview || !picker.isEmpty()) back();
		else if (size!=null) { size=null; slotPage=0; layout(); }
		else super.onClose2();
	}

	@Override public boolean mouseScrolled2(double x,double y,double amount) {
		if (picker.isEmpty() && tab!=2) return super.mouseScrolled2(x,y,amount);
		int delta=amount>0 ? -1 : 1;
		if (picker.equals(SCREENS)) {
			int next=Math.max(0,Math.min(pages-1,page+delta));
			if (page!=next) { page=next; focusScreen(screenPages.get(page).get(0)); }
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
		Slot slot=targets.isEmpty() ? null : targets.get(0);
		String title=picker.equals(POOL) ? "Image pool" : size!=null ? size+"   ·   Individual panels" : "Passenger Information";
		if (picker.equals(SCREENS)) title="Choose a screen";
		if (scriptPicker()) title=picker.equals(ROUTE_SCRIPTS) ? "Route script" : "Multimedia script";
		if (slot!=null) title=targets.size()==1 ? slot.label() : slot.size()+"   ·   All "+targets.size()+" panels";
		g.drawCenteredText(title,center,6,-1);
		int h=getHeightMapped()-78;
		if (preview) {
			long id=previewIds.isEmpty() ? 0 : previewIds.get(previewIndex);
			if (tab==0) {
				draw(g,PassengerTextures.map(snapshot,id,0,"",PassengerSurfaces.previewPaper(previewCars)),center,45+h/2,getWidthMapped()-16,h,9,UV.FULL);
				var script=PassengerTextures.routeOverlay(snapshot,0,bootTime,null,id);
				if (script!=null) draw(g,script,center,45+h/2,getWidthMapped()-16,h,9,UV.FULL);
			} else drawScreen(g,center,45+h/2,getWidthMapped()-16,h);
		} else if (picker.equals(SCREENS)) {
			int footer=getHeightMapped()-24;
			int cx=left+(width+screenColumn)/2;
			String key=targetKey();
			String name=targetScreen==null ? "All screens" : targetScreen.screenName()+(s.screens.containsKey(key) ? "  /  Custom" : "  /  Shared");
			g.drawCenteredText(name,cx,48,-1);
			int available=footer-79;
			drawScreen(g,cx,60+available/2,width-screenColumn,available);
			String script=s.script(key);
			String summary=s.playlist(key).size()+" GIFs"+(script.isEmpty() ? "" : "  /  "+script.substring(script.lastIndexOf('/')+1));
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
				int available=h-46;
				double scale=Math.min((width/3.0-8)/slot.width(),(double)available/slot.height());
				double w=slot.width()*scale, height=slot.height()*scale;
				double x0=left+width*5/6-w/2, y0=45+(available-height)/2;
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

	private void drawScreen(GraphicsHolder g,int cx,int cy,int maxWidth,int maxHeight) {
		var layers=PassengerTextures.display(snapshot,bootTime);
		double w=Math.min(maxWidth,Math.max(1,maxHeight)*16.0/9)/2,h=w*9/16;
		var cabin=PassengerSurfaces.cabin(previewScreen);
		if (cabin!=null) {
			drawRegion(g,cabin,cx-w,cy-h,cx+w,cy+h,UV.FULL);
			w*=CabinPreview.SCREEN_SCALE;
			h*=CabinPreview.SCREEN_SCALE;
		}
		drawRegion(g,layers.base(),cx-w,cy-h,cx+w,cy+h,UV.FULL);
		if (layers.script()!=null) drawRegion(g,layers.script(),cx-w,cy-h,cx+w,cy+h,UV.FULL);
		var mark=PassengerDisplay.WATERMARK;
		if (layers.watermark()!=null) drawRegion(g,layers.watermark(),cx-w+2*w*mark.u1(),cy-h+2*h*mark.v1(),cx+w,cy+h,UV.FULL);
	}

	private String marker(String item) {
		int order=picker.equals(MEDIA) ? s.playlist(targetKey()).indexOf(item) : -1;
		boolean checked=switch (picker) {
			case MEDIA -> order>=0;
			case POOL -> s.posterPool==null || s.posterPool.contains(item);
			default -> item.equals(selected);
		};
		return !checked ? "" : order<0 ? "✓" : Integer.toString(order+1);
	}

	private void drawThumbnail(GraphicsHolder g,ButtonWidgetExtension thumb,int index,int mx,int my) {
		String item=pageImages.get(index);
		boolean hover=thumb.isMouseOver2(mx,my) || thumb.isFocused2();
		String mark=markers[index];
		boolean checked=!mark.isEmpty();
		int x=thumb.getX2(), y=thumb.getY2(), w=thumb.getWidth2(), h=thumb.getHeight2();
		GuiDrawing d=new GuiDrawing(g);
		d.beginDrawingRectangle();
		d.drawRectangle(x,y,x+w,y+h,hover ? -1 : checked ? 0xff75db72 : 0xff686868);
		d.drawRectangle(x+2,y+2,x+w-2,y+h-2,0xff181818);
		d.finishDrawingRectangle();
		drawAsset(g,item,x+w/2,y+h/2,w-6,h-6);
		if (checked) {
			int labelWidth=GraphicsHolder.getTextWidth(mark)+6;
			d.beginDrawingRectangle();
			d.drawRectangle(x+2,y+2,x+2+labelWidth,y+15,0xff206532);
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
