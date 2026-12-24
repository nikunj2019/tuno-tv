package tv.indi.player;

import android.os.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import android.text.*;
import android.graphics.drawable.*;
import android.graphics.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;
import static tv.indi.player.Portal.*;

public final class MainActivity extends Playback {
    final List<Item> chosen=new ArrayList<>();
    final List<String> groups=new ArrayList<>();
    final Map<String,Integer> positions=new HashMap<>();
    String group="All channels";
    int limit=4;
    boolean selecting=false;
    Portal pending;
    ListView list;
    boolean held;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        JSONObject preset=defaults();
        String address=pref.getString("url",preset.optString("url")).trim();
        String mac=pref.getString("mac",preset.optString("mac")).trim();
        if(address.isEmpty()||mac.isEmpty())setup("");
        else connect(address,mac,pref.getString("sn",preset.optString("sn")),true);
    }
    void cancel(){
        if(pending!=null)pending.close();pending=null;
    }
    @Override protected void onDestroy(){cancel();super.onDestroy();}
    JSONObject defaults(){
        if(!pref.getBoolean("useDefaults",true))return new JSONObject();
        try(java.io.InputStream stream=getAssets().open("portal.json");
            java.io.BufferedReader input=new java.io.BufferedReader(new java.io.InputStreamReader(stream,"UTF-8"))){
            return new JSONObject(input.readLine());
        }catch(Exception e){return new JSONObject();}
    }
    void setup(String message){
        cancel();screen(channels.isEmpty()?this::finish:this::home,true);
        text("STALKER   /   MINISTRA",40,84,460,25,14,MINT,true);
        text("Connect your portal",38,115,540,56,39,TEXT,true);
        text("Use the details provided with your subscription.",40,173,550,28,16,SUB,false);
        JSONObject preset=defaults();
        EditText url=input("Portal URL   •   https://example.com/c/",pref.getString("url",preset.optString("url")),40,218,458);
        url.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        EditText mac=input("Registered MAC address",pref.getString("mac",preset.optString("mac")),40,278,458);
        EditText sn=input("Serial number   (optional)",pref.getString("sn",""),40,338,458);
        TextView connectButton=button(message.isEmpty()?"Connect":"Retry",40,405,224,47,()->{
            String address=url.getText().toString().trim();
            String id=mac.getText().toString().trim(),s=sn.getText().toString().trim();
            pref.edit().putString("draftUrl",address).putString("draftMac",id).putString("draftSn",s).apply();
            connect(address,id,s,false);
        });
        if(!channels.isEmpty())button("Back",278,405,220,47,this::home);
        if(preset.has("mac")||pref.contains("mac")){
            mac.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
            mac.setOnFocusChangeListener((v,f)->{
                mac.setTransformationMethod(f?null:android.text.method.PasswordTransformationMethod.getInstance());
                mac.setBackground(shape(CARD,9,f?MINT:0));
            });
        }
        if(!message.isEmpty()){
            url.setText(pref.getString("draftUrl",url.getText().toString()));
            mac.setText(pref.getString("draftMac",mac.getText().toString()));
            sn.setText(pref.getString("draftSn",sn.getText().toString()));
        }
        TextView note=text(message.isEmpty()?"Saved on this device only. Use HTTPS when available.":message,40,460,810,58,15,message.isEmpty()?SUB:0xffffc585,false);
        note.setSingleLine(false);if(!url.getText().toString().isEmpty()&&!mac.getText().toString().isEmpty())connectButton.requestFocus();
        else url.requestFocus();
    }
    void connect(String address,String id,String serial,boolean startup){
        cancel();
        try{pending=new Portal(address,id,serial);}catch(Problem ex){setup(ex.getMessage());return;}
        Portal next=pending;
        screen(()->setup("Connection canceled."),true);
        text("Opening Indi TV",40,152,680,66,41,TEXT,true);
        TextView state=text(next.stage,41,234,790,41,22,MINT,true);
        TextView elapsed=text("",41,281,700,34,17,SUB,false);
        button("Cancel",40,350,165,44,back).requestFocus();int mark=page;
        long start=SystemClock.elapsedRealtime();
        ui.post(new Runnable(){
            public void run(){
                if(pending!=next||page!=mark)return;
                long seconds=(SystemClock.elapsedRealtime()-start)/1000;
                if(seconds>=30){
                    setup(next.stage+"  •  Timed out after 30 seconds. Check your network or retry.");return;
                }
                state.setText(next.stage);
                elapsed.setText(seconds+"s elapsed    •    Back to edit portal details");
                ui.postDelayed(this,250);
            }
        });
        pool.execute(()->{
            try{
                List<Item> result=next.connect();
                later(mark,()->{
                    pending=null;
                    pref.edit().putString("url",address).putString("mac",id).putString("sn",serial)
                        .remove("draftUrl").remove("draftMac").remove("draftSn").apply();
                    ready(next,result);
                    if(next.nextPage>0)loadRemaining(next);
                    if(startup&&pref.getBoolean("auto",false)){
                        Item last=last();if(last!=null)play(last,"");
                    }
                });
            }catch(Exception e){later(mark,()->setup(next.stage+"  •  "+Portal.explain(e)));}
        });
    }
    void ready(Portal next,List<Item> result){
        release();if(portal!=null)portal.close();portal=next;partial=false;
        scope=Integer.toHexString((next.base+next.mac).hashCode())+".";
        previous=null;chosen.clear();positions.clear();channels.clear();channels.addAll(result);
        groups.clear();group="All channels";groups.add(group);groups.add("Favorites");
        Set<String> unique=new LinkedHashSet<>();for(Item i:channels)unique.add(i.group);groups.addAll(unique);
        home();
    }
    interface OnPage {void accept(List<Item> items);}
    OnPage updateRows;
    boolean partial;
    TextView sync;
    void loadRemaining(Portal active){
        partial=true;syncLabel();
        pool.execute(()->{
            try{
                while(active.nextPage>0&&!active.closed){
                    List<Item> items=active.more();
                    boolean complete=active.nextPage==0;
                    ui.post(()->{
                        if(portal!=active||active.closed)return;
                        channels.addAll(items);
                        for(Item i:items)if(!groups.contains(i.group))groups.add(i.group);
                        partial=!complete;syncLabel();
                        if(updateRows!=null)updateRows.accept(items);
                    });
                    if(!complete)Thread.sleep(150);
                }
            }catch(Exception e){
                ui.post(()->{if(active==portal&&!active.closed){
                    partial=false;syncLabel();say("Loaded "+channels.size()+" channels. Reconnect to refresh the full list.");
                }});
            }
        });
    }
    void syncLabel(){
        if(sync!=null)sync.setText(partial?"Loading more   •   "+channels.size():"");
    }
    Item last(){for(Item i:channels)if(i.id.equals(pref.getString(scope+"last","")))return i;return null;}
    boolean starred(Item i){return pref.getBoolean(scope+"star."+i.key(),false);}
    void star(Item i){
        boolean on=!starred(i);pref.edit().putBoolean(scope+"star."+i.key(),on).apply();
        say(on?"Added to favorites":"Removed from favorites");
        if(list!=null&&list.getParent()!=null)((BaseAdapter)list.getAdapter()).notifyDataSetChanged();
    }
    void home(){
        release();selecting=false;screen(this::finish,true);
        fade(0,INK,0,191,MATCH,217,true);
        button("Search",200,18,96,37,()->search(this::home));
        button("Live TV",307,18,94,37,this::switcher);
        button("Guide",412,18,87,37,()->guideList());
        button("Movies",510,18,94,37,()->catalog(MOVIE,1));
        button("Series",615,18,88,37,()->catalog(SERIES,1));
        button("Settings",714,18,96,37,this::settings);
        Item hero=last()==null?channels.get(0):last();
        text("LIVE TV"+"     /     "+hero.group.toUpperCase(Locale.ROOT),40,113,660,28,15,MINT,true);
        text(hero.now.isEmpty()?hero.name:hero.now,38,139,620,63,39,TEXT,true);
        text(hero.num+"    •    "+hero.name,41,202,650,30,18,SUB,false);
        button("▶   Watch",40,249,150,47,()->play(hero,"")).requestFocus();
        button("▦   Sports Mix",203,249,167,47,this::mixer);
        button("★   Favorites",383,249,153,47,()->{group="Favorites";switcher();});
        sync=text("",670,310,250,32,15,MINT,true);syncLabel();
        text("On now",39,307,500,38,23,TEXT,true);
        List<Item> top=new ArrayList<>();for(Item i:channels){if(top.size()==4)break;if(starred(i))top.add(i);}
        for(Item i:channels){if(top.size()==4)break;if(!top.contains(i))top.add(i);}
        for(int n=0;n<top.size();n++){
            Item i=top.get(n);int x=40+223*n;
            ImageView cover=new ImageView(this);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setBackground(shape(CARD,9,0));cover.setClipToOutline(true);
            box(layer,cover,x,354,210,111);
            if(i.art.startsWith("http"))com.bumptech.glide.Glide.with(this).load(i.art).fitCenter().into(cover);
            else cover.setImageResource(R.drawable.hills);
            fade(0,0xfa08101b,x,385,210,81,true);
            TextView card=button(i.name,x,354,210,112,()->play(i,""));
            card.setGravity(Gravity.START|Gravity.BOTTOM);card.setPadding(d(11),0,d(10),d(11));
            card.setBackground(shape(0,10,0));card.setTextColor(TEXT);
            card.setOnFocusChangeListener((v,f)->{
                card.setBackground(shape(0,10,f?MINT:0));card.setTextColor(f?MINT:TEXT);
            });
            epg(i,()->card.setText(i.now.isEmpty()?i.name:i.now));
        }
        hint("Hold OK   Search       •       Menu on a channel   Favorite       •       Back   Exit");
    }
    void settings(){
        screen(this::home,true);
        text("Settings",40,78,540,64,37,TEXT,true);
        button("Change portal",40,156,392,45,()->setup("")).requestFocus();
        button("Start on last channel     "+(pref.getBoolean("auto",false)?"On":"Off"),40,215,392,45,()->toggle("auto",false));
        button("Auto reconnect     "+(pref.getBoolean("retry",true)?"On":"Off"),40,274,392,45,()->toggle("retry",true));
        button("Forget saved portal and history",40,333,392,45,()->{
            screen(this::settings,true);text("Clear all local settings and favorites?",40,174,820,52,30,TEXT,true);
            button("Cancel",40,255,160,45,this::settings).requestFocus();
            button("Clear data",221,255,160,45,()->{
                if(portal!=null)portal.close();portal=null;channels.clear();chosen.clear();pref.edit().clear().putBoolean("useDefaults",false).apply();setup("");
            });
        });
        button("About Indi TV",40,392,392,45,()->{
            screen(this::settings,false);text("Indi TV   /   0.1.2 preview",40,77,800,56,32,TEXT,true);
            TextView v=text("Based on IPTVnator  •  4gray/iptvnator\n\n"+getString(R.string.notice),40,140,870,330,14,SUB,false);
            v.setSingleLine(false);hint("Back   Settings");
        });
        hint("Preview 0.1.2   •   "+channels.size()+" channels   •   "+"Stalker / Ministra");
    }
    void toggle(String k,boolean def){pref.edit().putBoolean(k,!pref.getBoolean(k,def)).apply();settings();}

    interface Pick{void choose(Item item);}
    boolean sidebar;
    void epg(Item item,Runnable done){
        if(!item.live()||!item.now.isEmpty())return;
        Portal p=portal;int mark=page;
        pool.execute(()->{try{if(!p.closed)p.guide(item);}catch(Exception ignored){}later(mark,done);});
    }
    class Rows extends BaseAdapter{
        List<Item> entries;boolean grid;
        Rows(List<Item> source,boolean guide){entries=source;grid=guide;}
        public int getCount(){return entries.size();}
        public Item getItem(int p){return entries.get(p);}
        public long getItemId(int p){return p;}
        public View getView(int p,View recycle,ViewGroup parent){
            Item i=getItem(p);
            LinearLayout row=new LinearLayout(MainActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(d(13),0,d(13),0);
            row.setLayoutParams(new AbsListView.LayoutParams(MATCH,d(grid?54:51)));
            StateListDrawable bg=new StateListDrawable();
            bg.addState(new int[]{android.R.attr.state_selected},shape(0xff17483f,8,MINT));
            bg.addState(new int[]{},shape(CARD,8,0));row.setBackground(bg);
            String prefix=selecting&&chosen.contains(i)?"✓  ":starred(i)?"★  ":"";
            TextView tag=label(prefix+(i.live()?i.num:i.type.equals(MOVIE)?"Film":"Series"),14,MINT,true);
            row.addView(tag,d(70),MATCH);
            TextView name=label(i.name,16,TEXT,true);
            row.addView(name,new LinearLayout.LayoutParams(0,MATCH,grid?1:1.3f));
            TextView current=label(i.now.isEmpty()?i.group:i.now,14,SUB,false);
            row.addView(current,new LinearLayout.LayoutParams(0,MATCH,1));
            if(grid)row.addView(label(i.next,14,SUB,false),new LinearLayout.LayoutParams(0,MATCH,1));
            return row;
        }
    }
    ListView rows(List<Item> data,int x,int y,int w,int h,boolean guide,String key,Pick pick){
        ListView lv=new ListView(this);list=lv;
        lv.setSelector(new ColorDrawable(0));lv.setDivider(new ColorDrawable(0));lv.setDividerHeight(d(5));
        Rows adapter=new Rows(data,guide);
        lv.setAdapter(adapter);lv.setOnItemClickListener((a,b,pos,id)->pick.choose(adapter.getItem(pos)));
        lv.setOnItemLongClickListener((a,b,pos,id)->{if(!selecting)search(!panes.isEmpty()?this::watching:this::home);return true;});
        lv.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(AdapterView<?> a){}
            public void onItemSelected(AdapterView<?> a,View v,int p,long id){
                positions.put(key,p);
                if(guide){
                    int mark=page;
                    ui.postDelayed(()->{
                        if(page!=mark||lv.getSelectedItemPosition()!=p)return;
                        for(int j=Math.max(0,lv.getFirstVisiblePosition());j<=Math.min(lv.getLastVisiblePosition(),data.size()-1);j++){
                            Item c=data.get(j);if(loaded.add(c.key()))epg(c,adapter::notifyDataSetChanged);
                        }
                    },280);
                }
            }});
        box(layer,lv,x,y,w,h);
        if(!data.isEmpty())lv.setSelection(Math.min(data.size()-1,positions.containsKey(key)?positions.get(key):0));
        return lv;
    }
    Set<String> loaded=new HashSet<>();
    @Override void clear(Runnable b){super.clear(b);sidebar=false;list=null;updateRows=null;sync=null;}
    void switcher(){
        boolean playing=!panes.isEmpty();
        if(playing){
            clear(this::watching);fade(INK,0x17070e18,0,0,740,MATCH,false);
        }else screen(this::home,true);
        sidebar=true;
        button("Search everything",34,70,240,41,()->search(this::switcher));
        button("Groups",286,70,118,41,this::categories);
        text("‹   "+group+"   ›",34,119,480,40,23,TEXT,true);
        List<Item> data=new ArrayList<>();
        for(Item i:channels)if(group.equals(groups.get(0))||(group.equals("Favorites")?starred(i):i.group.equals(group)))data.add(i);
        if(playing&&data.contains(panes.get(0).item))positions.put(group,data.indexOf(panes.get(0).item));
        if(data.isEmpty())text("Press Menu on a channel to favorite it.",36,220,490,55,18,SUB,false);
        else rows(data,34,167,470,315,false,group,i->play(i,"")).requestFocus();
        if(list!=null)updateRows=items->{
            for(Item i:items)if(group.equals(groups.get(0))||(group.equals("Favorites")?starred(i):i.group.equals(group)))data.add(i);
            ((Rows)list.getAdapter()).notifyDataSetChanged();
        };
        hint("← →   Groups       OK   Watch       Menu   Favorite       Hold OK   Search");
    }
    void categories(){
        screen(this::switcher,false);
        text("Channel groups",36,70,580,53,32,TEXT,true);
        List<Item> cats=new ArrayList<>();int n=0;
        for(String g:groups){
            Map<String,String> a=new HashMap<>();a.put("id",""+n++);a.put("name",g);a.put("genre","");
            cats.add(new Item(LIVE,new JSONObject(a),Collections.emptyMap()));
        }
        rows(cats,35,135,680,350,false,"groups",i->{group=i.name;switcher();}).requestFocus();
        hint("OK   Browse       Back   Channels");
    }
    void guideList(){
        screen(this::home,false);loaded.clear();
        text("TV guide",35,61,470,52,31,TEXT,true);
        text("CHANNEL",108,118,230,30,14,MINT,true);text("ON NOW",385,118,231,30,14,MINT,true);
        text("UP NEXT",653,118,224,30,14,MINT,true);
        rows(channels,35,153,890,332,true,"guide",i->play(i,"")).requestFocus();
        updateRows=items->((Rows)list.getAdapter()).notifyDataSetChanged();
        hint("OK   Watch       Menu   Favorite       •       Guide data depends on your provider");
    }
    void openGuide(Item i){
        clear(this::watching);fade(0,INK,0,188,MATCH,352,true);
        text(i.name,35,316,680,47,28,TEXT,true);
        TextView now=text("Now     "+i.now,35,368,800,39,19,MINT,true);
        TextView next=text("Next     "+i.next,35,412,800,39,17,TEXT,false);
        epg(i,()->{now.setText("Now     "+(i.now.isEmpty()?"Unavailable":i.now));next.setText("Next     "+i.next);});
        button("Full guide",760,398,155,44,this::guideList).requestFocus();hint("Back   Return to video");
    }
    void mixer(){
        if(panes.size()>1){chosen.clear();for(Pane p:panes)chosen.add(p.item);limit=chosen.size();}
        release();selecting=true;
        screen(this::home,false);
        text("Sports Mix",34,64,336,48,32,TEXT,true);
        button((limit==2?"✓  ":"")+"2 screens",399,67,134,40,()->layout(2));
        button((limit==4?"✓  ":"")+"4 screens",545,67,134,40,()->layout(4));
        TextView watch=button("Watch   "+chosen.size()+" / "+limit,692,67,230,40,()->{
            if(chosen.size()!=limit){say("Choose "+limit+" different channels");return;}
            selecting=false;mix(chosen);
        });
        text("Choose "+limit+" channels. Each game needs a separate supported stream.",36,116,866,34,16,SUB,false);
        EditText filter=input("Filter by name, group or number","",35,159,887);
        List<Item> matches=new ArrayList<>(channels);
        ListView lv=rows(matches,35,219,887,264,false,"mix",i->{
            if(!chosen.remove(i)){
                if(chosen.size()>=limit){say("Remove a channel before adding another");return;}chosen.add(i);
            }
            watch.setText("Watch   "+chosen.size()+" / "+limit);
            ((Rows)list.getAdapter()).notifyDataSetChanged();if(chosen.size()==limit)watch.requestFocus();
        });
        updateRows=items->{
            String s=filter.getText().toString();
            for(Item i:items)if(i.matches(s))matches.add(i);
            ((Rows)lv.getAdapter()).notifyDataSetChanged();
        };
        observe(filter,()->{
            matches.clear();String s=filter.getText().toString();for(Item i:channels)if(i.matches(s))matches.add(i);
            ((Rows)lv.getAdapter()).notifyDataSetChanged();lv.setSelection(0);
        });
        lv.requestFocus();hint("OK   Select / remove       •       In the grid, arrows move audio, OK expands, Menu edits");
    }
    void layout(int n){limit=n;while(chosen.size()>n)chosen.remove(chosen.size()-1);mixer();}
    void observe(EditText field,Runnable run){
        field.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(Editable e){run.run();}
        });
    }
    int revision;
    void search(Runnable onBack){
        screen(onBack,false);
        text("Search everything",36,70,690,48,31,TEXT,true);
        EditText q=input("Channels, shows, movies, series or numbers","",36,128,882);
        TextView count=text("Recent channels",36,181,874,32,15,SUB,false);
        List<Item> found=new ArrayList<>(channels);
        ListView lv=rows(found,36,220,882,264,false,"search",i->{
            if(i.live())play(i,"");else details(i,()->search(onBack));
        });
        Rows adapter=(Rows)lv.getAdapter();
        count.setText(channels.size()+" channels     •     Type to search across the portal");
        updateRows=items->{
            String term=q.getText().toString().trim();
            for(Item i:items)if(term.isEmpty()||i.matches(term))found.add(i);
            adapter.notifyDataSetChanged();
            count.setText(found.size()+" matches"+(partial?"   •   Loading more channels":""));
        };
        observe(q,()->{
            int rev=++revision,mark=page;String term=q.getText().toString().trim();
            found.clear();for(Item i:channels)if(term.isEmpty()||i.matches(term))found.add(i);

            adapter.notifyDataSetChanged();lv.setSelection(0);
            boolean remote=term.length()>=2;Portal p=portal;
            count.setText(found.size()+" matches"+(remote?"    •    Checking movies and series…":""));
            if(remote)ui.postDelayed(()->{
                if(page!=mark||revision!=rev)return;
                pool.execute(()->{
                    List<Item> more=new ArrayList<>();int failed=0;
                    for(String type:new String[]{MOVIE,SERIES})try{more.addAll(p.catalog(type,term,1,""));}catch(Exception e){failed++;}
                    String note=failed>0?"   •   Some catalogs unavailable":"   •   Top portal matches";
                    later(mark,()->{if(rev==revision){found.addAll(more);adapter.notifyDataSetChanged();count.setText(found.size()+" matches"+note);}});
                });
            },400);
        });
        q.setOnEditorActionListener((v,id,e)->{lv.requestFocus();((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(q.getWindowToken(),0);return true;});
        q.requestFocus();hint("OK   Keyboard / select       ↓   Browse results       Back   Return");
    }

    void catalog(String kind,int n){
        screen(this::home,false);int mark=page;Portal p=portal;
        text((kind.equals(MOVIE)?"Movies":"Series")+"    /    "+n,36,65,390,52,31,TEXT,true);
        button("Search",480,70,125,42,()->search(()->catalog(kind,n)));
        if(n>1)button("‹  Previous",619,70,137,42,()->catalog(kind,n-1));
        button("Next  ›",770,70,145,42,()->catalog(kind,n+1));
        TextView wait=text("Loading…",35,156,755,49,20,SUB,false);
        hint("OK   Details       Hold OK   Search       Back   Home");
        pool.execute(()->{
            try{
                List<Item> data=new ArrayList<>();
                data.addAll(p.catalog(kind,"",n,""));
                later(mark,()->{
                    if(data.isEmpty()){wait.setText("No more titles. Choose Previous or Back.");return;}
                    wait.setVisibility(View.GONE);
                    rows(data,35,139,881,343,false,kind+n,i->details(i,()->catalog(kind,n))).requestFocus();
                });
            }catch(Exception ex){later(mark,()->wait.setText("Catalog unavailable. Check your portal or try again."));}
        });
    }
    void details(Item item,Runnable parent){
        screen(parent,true);int mark=page;
        if(!item.art.isEmpty())art(item.art,600,69,295,396);
        text(item.group.toUpperCase(Locale.ROOT),39,95,530,30,16,MINT,true);
        text(item.name,37,132,541,62,37,TEXT,true);
        TextView about=text(item.description,39,198,530,95,17,SUB,false);
        about.setSingleLine(false);about.setMaxLines(4);
        boolean series=item.type.equals(SERIES)||item.data.optInt("is_series")==1||item.data.optJSONArray("series")!=null;
        if(!series){
            button(pref.getLong(scope+"position."+item.key()+".",0)>0?"▶   Resume":"▶   Watch now",39,310,180,48,()->play(item,"")).requestFocus();
        }else{
            about.setText("Loading episodes…");Portal p=portal;
            pool.execute(()->{
                List<Item> episodes=new ArrayList<>();
                try{
                    List<Item> seasons=item.data.optJSONArray("series")!=null?
                        Collections.singletonList(item):p.catalog(item.type,"",1,item.id);
                    for(Item season:seasons){
                        JSONArray a=season.data.optJSONArray("series");
                        if(a==null){if(!season.cmd.isEmpty())episodes.add(season);continue;}
                        for(int k=0;k<a.length();k++){
                            JSONObject d=new JSONObject(season.data.toString());
                            String ep=a.optString(k,""+(k+1));d.put("episode",ep);
                            d.put("name",season.name+"    •    Episode "+ep);episodes.add(new Item(MOVIE,d,Collections.emptyMap()));
                        }
                    }
                }catch(Exception ignored){}
                later(mark,()->{
                    about.setText(episodes.isEmpty()?"No supported episodes available.":"Select an episode");
                    if(!episodes.isEmpty())rows(episodes,39,284,532,193,false,"episodes."+item.id,i->play(i,i.data.optString("episode",""))).requestFocus();
                });
            });
        }
        hint("Back   Return to catalog");
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        int k=event.getKeyCode();boolean down=event.getAction()==KeyEvent.ACTION_DOWN;
        boolean ok=k==23||k==66;
        if(k==4)return super.dispatchKeyEvent(event);
        if(ok&&!down&&held){held=false;return true;}
        if(ok&&down&&event.getRepeatCount()==0)held=false;
        if(!channels.isEmpty()&&!selecting&&!(getCurrentFocus() instanceof EditText)){
            if(k==84||(ok&&event.isLongPress())){
                if(down&&!held){
                    held=ok;
                    search(!panes.isEmpty()?this::watching:this::home);
                }
                return true;
            }
        }
        if(full){
            if(ok){
                if(!down&&event.getAction()==KeyEvent.ACTION_UP)press(k);
                return true;
            }
            if((k>=19&&k<=22)||(k>=7&&k<=16)||k==82||k==85||k==126||k==127||k==166||k==167){
                if(down&&event.getRepeatCount()==0)press(k);return true;
            }
        }
        if(list!=null&&list.hasFocus()){
            if(sidebar&&(k==21||k==22)){
                if(down&&event.getRepeatCount()==0){
                    group=groups.get((groups.indexOf(group)+(k==21?-1:1)+groups.size())%groups.size());switcher();
                }return true;
            }
            if(k==82&&!selecting&&list.getSelectedItem()!=null){
                if(down&&event.getRepeatCount()==0)star((Item)list.getSelectedItem());return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }
}
