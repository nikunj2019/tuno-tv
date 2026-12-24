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

public final class MainActivity extends Customize {
    final List<Item> chosen=new ArrayList<>();
    final Map<String,Integer> positions=new HashMap<>();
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
    boolean editingPortal;
    void setup(String message){
        int inset=(vh()-540)/2;
        cancel();screen(portal==null?this::finish:this::home,true);editingPortal=true;
        text("STALKER   /   MINISTRA",40,inset+84,460,25,14,MINT,true);
        text("Connect your portal",38,inset+115,540,56,39,TEXT,true);
        text("Use the details provided with your subscription.",40,inset+173,550,28,16,SUB,false);
        JSONObject preset=defaults();
        EditText url=input("Portal URL   •   https://example.com/c/",pref.getString("url",preset.optString("url")),40,inset+218,458);
        url.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        EditText mac=input("Registered MAC address",pref.getString("mac",preset.optString("mac")),40,inset+278,458);
        EditText sn=input("Serial number   (optional)",pref.getString("sn",""),40,inset+338,458);
        TextView connectButton=button(message.isEmpty()?"Connect":"Retry",40,inset+405,224,47,()->{
            String address=url.getText().toString().trim();
            String id=mac.getText().toString().trim(),s=sn.getText().toString().trim();
            pref.edit().putString("draftUrl",address).putString("draftMac",id).putString("draftSn",s).apply();
            connect(address,id,s,false);
        });
        if(portal!=null)button("Back",278,inset+405,220,47,this::home);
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
        TextView note=text(message.isEmpty()?"Saved on this device only. Use HTTPS when available.":message,40,inset+460,810,58,15,message.isEmpty()?SUB:0xffffc585,false);
        note.setSingleLine(false);if(!url.getText().toString().isEmpty()&&!mac.getText().toString().isEmpty())connectButton.requestFocus();
        else url.requestFocus();
    }
    void connect(String address,String id,String serial,boolean startup){
        int inset=(vh()-540)/2;
        cancel();
        try{pending=new Portal(address,id,serial);}catch(Problem ex){setup(ex.getMessage());return;}
        Portal next=pending;
        HomePrefs prefs=new HomePrefs(pref,scopeOf(next));
        next.configure(prefs.hidden(),prefs.family());
        screen(()->setup("Connection canceled."),true);
        text("Opening Indi TV",40,inset+152,680,66,41,TEXT,true);
        TextView state=text(next.stage,41,inset+234,790,41,22,MINT,true);
        TextView elapsed=text("",41,inset+281,700,34,17,SUB,false);
        button("Cancel",40,inset+350,165,44,back).requestFocus();int mark=page;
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
                    ready(next,result,startup);
                    if(next.nextPage>0)loadRemaining(next);

                });
            }catch(Exception e){later(mark,()->setup(next.stage+"  •  "+Portal.explain(e)));}
        });
    }
    String scopeOf(Portal p){return Integer.toHexString((p.base+p.mac).hashCode())+".";}
    long connectedAt;
    final Runnable syncTimer=new Runnable(){
        @Override public void run(){
            if(portal==null||portal.closed)return;
            if(front&&atHome()&&pending==null&&panes.isEmpty()&&SystemClock.elapsedRealtime()-connectedAt>=900000){
                refreshPortal();return;
            }
            ui.postDelayed(this,60000);
        }
    };
    void refreshPortal(){
        if(portal==null||pending!=null)return;
        String address=pref.getString("url",""),id=portal.mac,sn=portal.serial;
        // Visibility edits and provider refreshes must never fall back to a stale session.
        release();portal.close();portal=null;channels.clear();chosen.clear();catalogReset();
        library=null;ui.removeCallbacks(syncTimer);
        connect(address,id,sn,false);
    }
    @Override protected void onStart(){
        // Do not restart an old direct stream before renewing a stale subscription.
        boolean renew=!front&&portal!=null&&pending==null&&!customizing&&!editingPortal
            &&SystemClock.elapsedRealtime()-connectedAt>=300000;
        if(renew)release();
        super.onStart();
        if(renew)refreshPortal();
    }
    @Override void applyHomeSettings(boolean reload){
        if(reload)refreshPortal();else{catalogReset();home();}
    }
    void ready(Portal next,List<Item> result,boolean startup){
        release();if(portal!=null)portal.close();portal=next;partial=false;
        scope=scopeOf(next);connectedAt=SystemClock.elapsedRealtime();
        ui.removeCallbacks(syncTimer);ui.postDelayed(syncTimer,900000);
        previous=null;mixQuery="";sportsOnly=false;chosen.clear();positions.clear();channels.clear();channels.addAll(result);
        partial=next.nextPage>0;catalogReset();
        library=new LibraryRows(next);library.live(channels,partial);
        resumePending=-1;String target=startup?new HomePrefs(pref,scope).startup():HOME;
        home();
        startupPending=startup;
        loadLibrary(()->{
            if(startupPending&&atHome()&&(MOVIE.equals(target)||SERIES.equals(target))&&available(target))section(target);
        });
        if("last".equals(target)){
            Item last=last();if(last!=null)play(last,"");
            else if(partial)resumePending=page;
        }else if(!HOME.equals(target)&&!MOVIE.equals(target)&&!SERIES.equals(target)&&available(target))section(target);
    }
    interface OnPage {void accept(List<Item> items);}
    OnPage updateRows;
    boolean partial;int resumePending=-1;
    boolean syncing(){return partial;}
    void retrySync(){
        if(!pausedSync||portal==null)return;
        pausedSync=false;loadRemaining(portal);
        if(updateRows!=null)updateRows.accept(Collections.emptyList());
    }
    void loadRemaining(Portal active){
        partial=true;
        pool.execute(()->{
            try{
                boolean bulk=active.total>100&&active.total!=Integer.MAX_VALUE;
                while(active.nextPage>0&&!active.closed){
                    List<Item> rows=Collections.emptyList();
                    if(bulk){
                        bulk=false;
                        try{rows=active.bulkRemaining();}
                        catch(InterruptedException e){return;}
                        catch(Exception ignored){/* Keep the original page cursor. */}
                    }
                    if(rows.isEmpty()&&active.nextPage>0)rows=active.more();
                    List<Item> items=rows;
                    boolean complete=active.nextPage==0;
                    ui.post(()->{
                        if(portal!=active||active.closed)return;
                        channels.addAll(items);indexed(items);partial=!complete;
                        if(browser!=null)browser.appended(items);
                        if(updateRows!=null)updateRows.accept(items);
                        if(startupPending&&resumePending>=0&&atHome()){
                            Item last=last();if(last!=null){resumePending=-1;play(last,"");}
                        }
                        if(complete||channels.size()==items.size()){
                            library.live(channels,partial);refreshShowcase();
                        }
                    });
                    if(!complete)Thread.sleep(150);
                }
            }catch(Exception e){
                ui.post(()->{if(active==portal&&!active.closed){
                    pausedSync=true;
                    if(browser!=null)browser.status();
                    if(updateRows!=null)updateRows.accept(Collections.emptyList());
                    say("Channel loading paused. Choose a group to browse directly.");
                }});
            }
        });
    }
    Item last(){String id=pref.getString(scope+"last","");if(!id.isEmpty())for(Item i:channels)if(i.id.equals(id))return i;return null;}
    boolean starred(Item i){return pref.getBoolean(scope+"star."+i.key(),false);}
    void star(Item i){
        boolean on=!starred(i);pref.edit().putBoolean(scope+"star."+i.key(),on).apply();
        if(on)starredIds.add(i.key());else starredIds.remove(i.key());say(on?"Added to favorites":"Removed from favorites");
        if(list!=null&&list.getParent()!=null)((BaseAdapter)list.getAdapter()).notifyDataSetChanged();
    }
    void settings(){settingsAt(0);}
    void settingsAt(int active){
        clear(this::home);redraw=()->settingsAt(active);layer.setBackgroundColor(INK);
        navigation("settings");
        int y=82+(vh()-540)/3;
        text("Settings",32,y,400,46,32,TEXT,true);
        View panel=new View(this);panel.setBackground(shape(PANEL,14,0));box(layer,panel,467,y+62,458,321);
        text("PLAYBACK",491,y+84,388,26,13,MINT,true);
        lines("Fit shows the whole picture. Fill crops the edges to use the entire screen.",491,y+120,403,74,17,TEXT,3,true);
        lines("For sports and news, Fit keeps scoreboards and tickers in view.",491,y+201,404,62,16,SUB,3,false);
        text("YOUR LIBRARY",491,y+278,397,26,13,MINT,true);
        text(number(channels.size())+" live channels   ·   "+portal.groups.size()+" groups",491,y+307,404,28,16,TEXT,true);
        button("Refresh from portal",490,y+337,406,36,this::refreshPortal);
        TextView[] rows=new TextView[6];
        rows[0]=button("Customize Home",34,y+61,403,46,this::customize);
        rows[1]=button("Change portal",34,y+116,403,46,()->setup(""));
        rows[2]=button("Auto reconnect     "+(pref.getBoolean("retry",true)?"On":"Off"),34,y+171,403,46,()->toggle("retry",true));
        rows[3]=button(videoFitLabel(),34,y+226,403,46,()->{toggleVideoFit();settingsAt(3);});
        rows[4]=button("Forget saved portal and history",34,y+281,403,46,()->{
            screen(this::settings,true);text("Clear all local settings and favorites?",40,174,820,52,30,TEXT,true);
            button("Cancel",40,255,160,45,this::settings).requestFocus();
            button("Clear data",221,255,160,45,()->{
                if(portal!=null)portal.close();portal=null;library=null;ui.removeCallbacks(syncTimer);channels.clear();chosen.clear();catalogReset();pref.edit().clear().putBoolean("useDefaults",false).apply();setup("");
            });
        });
        rows[5]=button("About Indi TV",34,y+336,403,46,()->{
            screen(this::settings,false);text("Indi TV   /   0.4.0 preview",40,77,800,56,32,TEXT,true);
            TextView v=text("Based on IPTVnator  •  4gray/iptvnator\n\n"+getString(R.string.notice),40,140,870,vh()-210,14,SUB,false);
            v.setSingleLine(false);keys("Back","Settings");
        });
        for(TextView t:rows){t.setGravity(Gravity.CENTER_VERTICAL);t.setPadding(d(16),0,0,0);}
        rows[active].requestFocus();hint("Indi TV  0.4.0     •     Stalker / Ministra");
    }
    void toggle(String k,boolean def){pref.edit().putBoolean(k,!pref.getBoolean(k,def)).apply();settingsAt("auto".equals(k)?1:2);}

    interface Pick{void choose(Item item);}
    int rowHeight=50;
    void epg(Item item,Runnable done){
        if(!item.live()||item.guideFresh())return;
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
            String prefix=selecting&&chosen.contains(i)?"✓  ":starred(i)?"★  ":"";
            if(recycle instanceof LinearLayout){
                LinearLayout cached=(LinearLayout)recycle;
                ((TextView)cached.getChildAt(0)).setText(prefix+(i.live()?i.num:i.type.equals(MOVIE)?"Film":"Series"));
                ((TextView)cached.getChildAt(1)).setText(i.name);
                ((TextView)cached.getChildAt(2)).setText(i.now.isEmpty()?i.group:i.group+"    ·    "+i.now);
                if(grid)((TextView)cached.getChildAt(3)).setText(i.next);
                cached.setBackground(rowBg(p%2==0?PANEL:0xff101014));return cached;
            }
            LinearLayout row=new LinearLayout(MainActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(d(13),0,d(13),0);
            row.setLayoutParams(new AbsListView.LayoutParams(MATCH,rowHeight));
            row.setBackground(rowBg(p%2==0?PANEL:0xff101014));
            TextView tag=label(prefix+(i.live()?i.num:i.type.equals(MOVIE)?"Film":"Series"),14,MINT,true);
            row.addView(tag,d(70),MATCH);
            TextView name=label(i.name,16,TEXT,true);
            row.addView(name,new LinearLayout.LayoutParams(0,MATCH,grid?1:1.3f));
            TextView current=label(i.now.isEmpty()?i.group:i.group+"    ·    "+i.now,14,SUB,false);
            row.addView(current,new LinearLayout.LayoutParams(0,MATCH,1));
            if(grid)row.addView(label(i.next,14,SUB,false),new LinearLayout.LayoutParams(0,MATCH,1));
            return row;
        }
    }
    ListView rows(List<Item> data,int x,int y,int w,int h,boolean guide,String key,Pick pick){
        ListView lv=new ListView(this);list=lv;
        lv.setSelector(new ColorDrawable(0));lv.setDivider(new ColorDrawable(0));lv.setDividerHeight(d(3));int complete=Math.max(1,Math.round(h/49f));
        rowHeight=(d(h)+d(3))/complete-d(3);
        Rows adapter=new Rows(data,guide);
        lv.setAdapter(adapter);lv.setOnItemClickListener((a,b,pos,id)->{if(pos>=0&&pos<adapter.getCount())pick.choose(adapter.getItem(pos));});
        lv.setOnItemLongClickListener((a,b,pos,id)->{if(!selecting)search(browser!=null?browser::restore:!panes.isEmpty()?this::watching:this::home);return true;});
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
        lv.getLayoutParams().height=(rowHeight+d(3))*complete-d(3);
        if(!data.isEmpty())lv.setSelection(Math.min(data.size()-1,positions.containsKey(key)?positions.get(key):0));
        return lv;
    }
    Set<String> loaded=new HashSet<>();
    @Override void clear(Runnable b){super.clear(b);editingPortal=false;list=null;updateRows=null;selecting=false;}
    void openGuide(Item i){
        clear(this::watching);redraw=()->openGuide(i);fade(0,INK,0,vh()-352,MATCH,352,true);
        text(i.name,35,vh()-224,680,47,28,TEXT,true);
        TextView now=text("Now     "+i.now,35,vh()-172,800,39,19,MINT,true);
        TextView next=text("Next     "+i.next,35,vh()-128,800,39,17,TEXT,false);
        epg(i,()->{now.setText("Now     "+(i.now.isEmpty()?"Unavailable":i.now));next.setText("Next     "+i.next);});
        button("Full guide",760,vh()-142,155,44,this::guideList).requestFocus();keys("Back","Return to video");
    }
    String mixQuery="";
    boolean sportsOnly;
    void mixer(){
        if(panes.size()>1){chosen.clear();for(Pane p:panes)chosen.add(p.item);limit=chosen.size();}
        release();origin=null;returnTo=null;
        clear(this::home);layer.setBackgroundColor(INK);navigation("mix");selecting=true;redraw=this::mixer;
        text("Sports Mix",31,70,350,44,31,TEXT,true);
        text("Select feeds",637,75,150,35,18,SUB,true);
        for(int n:new int[]{2,4}){
            TextView size=button(n+" up",n==2?786:862,75,68,36,()->layout(n));
            if(n==limit){
                size.setTextColor(MINT);size.setBackground(shape(AQUA,8,MINT));
                size.setOnFocusChangeListener((v,f)->{size.setTextColor(f?INK:MINT);size.setBackground(shape(f?MINT:AQUA,8,MINT));});
            }
        }
        EditText filter=input("Filter by name, group or number",mixQuery,32,127,413);
        TextView sports=button(sportsOnly?"✓   Sports only":"Sports only",456,127,149,46,()->{sportsOnly=!sportsOnly;mixer();});
        if(sportsOnly)sports.setTextColor(MINT);
        int space=vh()-187;
        View card=new View(this);card.setBackground(shape(PANEL,14,0));box(layer,card,629,127,303,space);
        TextView watch=button("",645,vh()-117,271,46,()->{
            if(chosen.size()!=limit){say("Choose "+limit+" different channels");return;}
            selecting=false;mix(chosen);
        });
        int slot=Math.min(88,(space-138)/limit);
        TextView[] slots=new TextView[limit];
        Runnable update=()->{
            watch.setText("Watch   "+chosen.size()+" / "+limit);
            for(int j=0;j<limit;j++){
                TextView v=slots[j];boolean on=j<chosen.size();
                String label=on?chosen.get(j).name:"Choose channel";
                v.setText("0"+(j+1)+"     "+label);
                v.setTextColor(v.isFocused()?INK:on?MINT:FAINT);
                v.setBackground(shape(v.isFocused()?MINT:on?AQUA:0xff222228,9,0));
            }
        };
        for(int j=0;j<limit;j++){
            int index=j;
            TextView v=button("",645,143+j*slot,271,slot-6,()->{
                if(index<chosen.size()){chosen.remove(index);update.run();((Rows)list.getAdapter()).notifyDataSetChanged();}
                else list.requestFocus();
            });
            slots[j]=v;v.setPadding(d(11),0,d(8),0);v.setGravity(Gravity.CENTER_VERTICAL);
            v.setTextSize(0,d(15));v.setOnFocusChangeListener((a,f)->update.run());
        }
        update.run();
        lines("Select a game here to remove it.",646,147+slot*limit,270,51,13,SUB,3,false);
        Set<String> sportsIds=new HashSet<>();
        for(Map.Entry<String,String> row:portal.groups.entrySet())if(Grouping.sports(row.getValue()))sportsIds.add(row.getKey());
        List<Item> matches=new ArrayList<>();
        ListView lv=rows(matches,32,187,573,vh()-242,false,"mix",i->{
            if(!chosen.remove(i)){
                if(chosen.size()>=limit){say("Remove a channel before adding another");return;}chosen.add(i);
            }
            update.run();((Rows)list.getAdapter()).notifyDataSetChanged();
            if(chosen.size()==limit)watch.requestFocus();
        });
        TextView none=text("",32,228,540,40,16,FAINT,false);none.setClickable(false);none.setVisibility(View.GONE);
        Runnable refresh=()->{
            matches.clear();
            for(Item i:channels){
                if(sportsOnly){
                    if(!sportsIds.contains(i.categoryId)&&!Grouping.sports(i.name))continue;
                }
                if(i.matches(mixQuery))matches.add(i);
            }
            none.setVisibility(matches.isEmpty()?View.VISIBLE:View.GONE);
            none.setText(!matches.isEmpty()?"":partial?"Looking for channels…":"No channels match this filter.");
            ((Rows)lv.getAdapter()).notifyDataSetChanged();
        };
        ime(filter,lv);refresh.run();updateRows=items->refresh.run();
        observe(filter,()->{mixQuery=filter.getText().toString().trim();refresh.run();lv.setSelection(0);});
        if(!matches.isEmpty())lv.requestFocus();else sports.requestFocus();
        keys("OK","Add or remove","↓","Browse","Back","Home");
    }
    void layout(int n){limit=n;while(chosen.size()>n)chosen.remove(chosen.size()-1);mixer();}
    void observe(EditText field,Runnable run){
        field.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(Editable e){run.run();}
        });
    }
    volatile int revision;
    void search(Runnable onBack){find(onBack,"",0,-1);}
    void find(Runnable onBack,String value,int scopeIndex,int selected){
        clear(onBack);layer.setBackgroundColor(INK);navigation(SEARCH);
        text("Search everything",30,68,328,45,28,TEXT,true);
        String[] scopes={"Everything","Live TV","Movies","Series"};
        String[] ids={"",LIVE,MOVIE,SERIES};int visible=0;
        for(int n=0;n<ids.length;n++)if(n==0||available(ids[n]))visible++;
        EditText q=input("Search titles, channels, numbers or languages",value,30,124,900);
        for(int j=0;j<scopes.length;j++){
            if(j>0&&!available(ids[j]))continue;
            int pos=j;
            TextView b=button(scopes[j],935-128*visible--,74,123,36,()->find(onBack,q.getText().toString(),pos,-1));
            if(j==scopeIndex){
                b.setTextColor(MINT);b.setBackground(shape(AQUA,9,MINT));
                b.setOnFocusChangeListener((v,f)->{b.setBackground(shape(f?MINT:AQUA,9,MINT));b.setTextColor(f?INK:MINT);});
            }
        }
        TextView count=text("",31,173,890,30,14,FAINT,false);
        count.setOnClickListener(v->{if(pausedSync)retrySync();});
        count.setOnFocusChangeListener((v,f)->v.setBackground(shape(f?AQUA:0,6,f?MINT:0)));
        List<Item> found=new ArrayList<>(),remote=new ArrayList<>();
        ListView lv=rows(found,30,208,900,vh()-258,false,"search",i->{
            int pos=keyIndex(found,i);
            String term=q.getText().toString();
            Runnable parent=()->find(onBack,term,scopeIndex,Math.max(0,pos));
            origin=null;returnTo=parent;
            if(i.live())play(i,"");else details(i,parent);
        });
        Rows adapter=(Rows)lv.getAdapter();
        int mark=page;Portal owner=portal;
        final String[] status={""};
        final boolean[] restoring={selected>=0};
        Runnable refresh=()->{
            String term=q.getText().toString().trim();
            found.clear();
            if(scopeIndex<2)for(Item i:channels)if(term.isEmpty()||i.matches(term))found.add(i);
            found.addAll(remote);adapter.notifyDataSetChanged();
            String msg=term.isEmpty()?(scopeIndex<2?number(found.size())+" channels"+(partial?" loaded":""):"Enter a title to search"):
                found.isEmpty()&&status[0].isEmpty()?"No results":number(found.size())+" matches";
            count.setFocusable(pausedSync&&scopeIndex<2);
            count.setText(msg+status[0]+(partial&&scopeIndex<2?pausedSync?"    •    Sync paused. Select to retry":"     •     Loading channels":""));
            if(restoring[0]&&found.size()>selected){lv.requestFocus();lv.setSelection(selected);restoring[0]=false;}
        };
        updateRows=items->refresh.run();
        Runnable run=()->{
            int rev=++revision;String term=q.getText().toString().trim();
            boolean online=term.length()>=2&&scopeIndex!=1&&(available(MOVIE)||available(SERIES)||library.loading);
            status[0]=online?"    •    Checking the portal…":"";
            remote.clear();refresh.run();
            if(online)ui.postDelayed(()->{
                if(page!=mark||revision!=rev)return;
                pool.execute(()->{
                    Map<String,Item> matches=new LinkedHashMap<>();boolean failed=false;
                    for(String type:new String[]{MOVIE,SERIES}){
                        if(scopeIndex==2&&type.equals(SERIES))continue;
                        try{
                            owner.categories(type);if(!owner.canList(type))continue;
                            for(int n=1;n<=4&&revision==rev&&!owner.closed;n++){
                                Portal.Page part=owner.listing(type,"*",term,n);
                                int before=matches.size();
                                for(Item it:part.items){
                                    if(scopeIndex==3&&MOVIE.equals(type)&&!isShow(it))continue;
                                    matches.put(it.key(),it);
                                }
                                if(matches.size()>before||!part.hasMore)break;
                            }
                        }catch(Exception e){if(MOVIE.equals(type))failed=true;}
                    }
                    String note=failed?"    •    Catalog search unavailable":matches.isEmpty()?"":"    •    Top portal results";
                    later(mark,()->{if(revision==rev){remote.addAll(matches.values());status[0]=note;refresh.run();}});
                });
            },350);
        };
        observe(q,()->{restoring[0]=false;lv.setSelection(0);run.run();});
        ime(q,lv);q.requestFocus();run.run();
        redraw=()->find(onBack,q.getText().toString(),scopeIndex,lv.hasFocus()?lv.getSelectedItemPosition():-1);
        keys("OK","Type or select","↓","Browse results","Back","Return");
    }
    static boolean isShow(Item i){
        JSONArray a=i.data.optJSONArray("series");
        String title=i.group.toUpperCase(Locale.ROOT);
        return SERIES.equals(i.type)||i.data.optInt("is_series")==1||a!=null&&a.length()>0||
            title.contains("SERIES")||title.contains("TV SHOW");
    }
    void details(Item item,Runnable parent){
        if(library!=null&&portal.allowed(item))library.validated.put(item.key(),item);
        screen(parent,false);int mark=page;
        redraw=()->details(item,parent);returnTo=parent;
        fade(0xff102739,INK,0,63,MATCH,vh()-63,true);
        if(!item.art.isEmpty())art(item.art,612,80,282,401);
        else{
            TextView monogram=text(initials(item.name),612,80,282,401,60,MINT,true);
            monogram.setBackground(shape(PANEL,14,0));monogram.setGravity(Gravity.CENTER);
        }
        text(item.group.toUpperCase(Locale.ROOT),39,95,530,30,16,MINT,true);
        lines(item.name,38,131,538,76,item.name.length()>29?26:31,TEXT,2,true);
        ArrayList<String> meta=new ArrayList<>();
        for(String field:new String[]{"year","country","genres_str","director"}){
            String detail=Portal.first(item.data,field);
            if(!detail.isEmpty()&&!detail.equals("0"))meta.add(detail);
        }
        text(TextUtils.join("    ·    ",meta),39,207,540,28,14,MINT,true);
        TextView about=text(item.description,39,242,530,95,17,SUB,false);
        about.setSingleLine(false);about.setMaxLines(4);about.setGravity(Gravity.TOP);
        boolean series=item.type.equals(SERIES)||item.data.optInt("is_series")==1||(item.data.optJSONArray("series")!=null&&item.data.optJSONArray("series").length()>0);
        if(!series){
            button(pref.getLong(scope+"position."+item.key()+".",0)>0?"▶   Resume":"▶   Watch now",39,356,180,48,()->play(item,"")).requestFocus();
        }else{
            about.setGravity(Gravity.TOP);about.setText("Loading episodes…");Portal p=portal;
            pool.execute(()->{
                List<Item> episodes=new ArrayList<>();
                try{
                    List<Item> seasons=item.data.optJSONArray("series")!=null&&item.data.optJSONArray("series").length()>0?
                        Collections.singletonList(item):p.seasons(item);
                    for(Item season:seasons){
                        JSONArray a=season.data.optJSONArray("series");
                        if(a==null){if(!season.cmd.isEmpty())episodes.add(season);continue;}
                        for(int k=0;k<a.length();k++){
                            JSONObject d=new JSONObject(season.data.toString());
                            String ep=a.optString(k,""+(k+1));d.put("episode",ep);
                            d.put("name",season.name+"    •    Episode "+ep);episodes.add(p.episode(season,d));
                        }
                    }
                }catch(Exception ignored){}
                later(mark,()->{
                    about.setText(episodes.isEmpty()?"No supported episodes available.":"Select an episode");
                    if(!episodes.isEmpty()){
                        String key="episodes."+item.id;
                        for(History.Record r:History.read(pref.getString(scope+"continue","[]"))){
                            if(!r.matches(item))continue;
                            for(int n=0;n<episodes.size();n++){
                                Item entry=episodes.get(n);
                                if(entry.id.equals(r.season)&&entry.data.optString("episode","").equals(r.episode)){
                                    positions.put(key,n);about.setText("Resume   ·   "+entry.name);break;
                                }
                            }
                        }
                        rows(episodes,39,284,532,vh()-340,false,key,i->play(i,i.data.optString("episode",""),item)).requestFocus();
                    }
                });
            });
        }
        if(vh()>670){
            String cast=Portal.first(item.data,"actors");
            if(!cast.isEmpty()){text("CAST",612,515,282,28,13,MINT,true);lines(cast,612,550,282,vh()-617,15,SUB,(vh()-617)/20,false);}
        }
        keys("Back","Return to catalog");
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        if(event.getAction()==MotionEvent.ACTION_DOWN){startupPending=false;resumePending=-1;}
        return super.dispatchTouchEvent(event);
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        if(event.getAction()==KeyEvent.ACTION_DOWN){startupPending=false;resumePending=-1;}
        int k=event.getKeyCode();boolean down=event.getAction()==KeyEvent.ACTION_DOWN;
        boolean ok=k==23||k==66;
        if(k==4)return super.dispatchKeyEvent(event);
        if(ok&&!down&&held){held=false;return true;}
        if(ok&&down&&event.getRepeatCount()==0)held=false;
        if(portal!=null&&!editingPortal&&!customizing&&!selecting&&pending==null&&(k==84||!(getCurrentFocus() instanceof EditText))){
            if(k==84||(ok&&event.isLongPress())){
                if(down&&!held){
                    held=ok;
                    search(browser!=null?browser::restore:!panes.isEmpty()?this::watching:this::home);
                }
                return true;
            }
        }
        if(full){
            if(dispatchSeek(event))return true;
            if(ok){
                if(!down&&event.getAction()==KeyEvent.ACTION_UP)press(k);
                return true;
            }
            if((k>=19&&k<=22)||(k>=7&&k<=16)||k==82||k==85||k==126||k==127||k==166||k==167){
                if(down&&event.getRepeatCount()==0)press(k);return true;
            }
        }
        if(list!=null&&list.hasFocus()){
            if(k==82&&!selecting&&list.getSelectedItem() instanceof Item&&((Item)list.getSelectedItem()).live()){
                if(down&&event.getRepeatCount()==0)star((Item)list.getSelectedItem());return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }
}
