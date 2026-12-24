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

public final class MainActivity extends Browse {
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
        partial=next.nextPage>0;catalogReset();home();
    }
    interface OnPage {void accept(List<Item> items);}
    OnPage updateRows;
    boolean partial;
    boolean syncing(){return partial;}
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
                        if(complete)refreshShowcase();
                    });
                    if(!complete)Thread.sleep(150);
                }
            }catch(Exception e){
                ui.post(()->{if(active==portal&&!active.closed){
                    say("Channel loading paused. Choose a group to browse directly.");
                }});
            }
        });
    }
    Item last(){for(Item i:channels)if(i.id.equals(pref.getString(scope+"last","")))return i;return null;}
    boolean starred(Item i){return pref.getBoolean(scope+"star."+i.key(),false);}
    void star(Item i){
        boolean on=!starred(i);pref.edit().putBoolean(scope+"star."+i.key(),on).apply();
        stars=Math.max(0,stars+(on?1:-1));say(on?"Added to favorites":"Removed from favorites");
        if(list!=null&&list.getParent()!=null)((BaseAdapter)list.getAdapter()).notifyDataSetChanged();
    }
    void settings(){
        screen(this::home,true);redraw=this::settings;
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
        button(videoFitLabel(),40,392,392,45,()->{toggleVideoFit();settings();});
        button("About Indi TV",40,451,392,45,()->{
            screen(this::settings,false);text("Indi TV   /   0.2.0 preview",40,77,800,56,32,TEXT,true);
            TextView v=text("Based on IPTVnator  •  4gray/iptvnator\n\n"+getString(R.string.notice),40,140,870,330,14,SUB,false);
            v.setSingleLine(false);hint("Back   Settings");
        });
        hint("Preview 0.2.0   •   "+channels.size()+" channels   •   "+"Stalker / Ministra");
    }
    void toggle(String k,boolean def){pref.edit().putBoolean(k,!pref.getBoolean(k,def)).apply();settings();}

    interface Pick{void choose(Item item);}
    int rowHeight=50;
    void epg(Item item,Runnable done){
        if(!item.live()||!item.next.isEmpty())return;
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
            row.setLayoutParams(new AbsListView.LayoutParams(MATCH,d(rowHeight-3)));
            StateListDrawable bg=new StateListDrawable();
            bg.addState(new int[]{android.R.attr.state_selected},shape(0xff17483f,8,MINT));
            bg.addState(new int[]{},shape(CARD,8,0));row.setBackground(bg);
            String prefix=selecting&&chosen.contains(i)?"✓  ":starred(i)?"★  ":"";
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
        lv.setSelector(new ColorDrawable(0));lv.setDivider(new ColorDrawable(0));lv.setDividerHeight(d(3));rowHeight=rowStep(h,49);
        Rows adapter=new Rows(data,guide);
        lv.setAdapter(adapter);lv.setOnItemClickListener((a,b,pos,id)->pick.choose(adapter.getItem(pos)));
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
        if(!data.isEmpty())lv.setSelection(Math.min(data.size()-1,positions.containsKey(key)?positions.get(key):0));
        return lv;
    }
    Set<String> loaded=new HashSet<>();
    @Override void clear(Runnable b){super.clear(b);list=null;updateRows=null;selecting=false;}
    void openGuide(Item i){
        clear(this::watching);redraw=()->openGuide(i);fade(0,INK,0,vh()-352,MATCH,352,true);
        text(i.name,35,vh()-224,680,47,28,TEXT,true);
        TextView now=text("Now     "+i.now,35,vh()-172,800,39,19,MINT,true);
        TextView next=text("Next     "+i.next,35,vh()-128,800,39,17,TEXT,false);
        epg(i,()->{now.setText("Now     "+(i.now.isEmpty()?"Unavailable":i.now));next.setText("Next     "+i.next);});
        button("Full guide",760,vh()-142,155,44,this::guideList).requestFocus();hint("Back   Return to video");
    }
    void mixer(){
        if(panes.size()>1){chosen.clear();for(Pane p:panes)chosen.add(p.item);limit=chosen.size();}
        release();origin=null;returnTo=null;
        clear(this::home);layer.setBackgroundColor(INK);navigation("mix");selecting=true;redraw=this::mixer;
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
        ListView lv=rows(matches,35,219,887,vh()-270,false,"mix",i->{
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
    void search(Runnable onBack){find(onBack,"",0,0);}
    void find(Runnable onBack,String value,int scopeIndex,int selected){
        clear(onBack);layer.setBackgroundColor(INK);navigation(SEARCH);
        text("Search everything",30,68,328,45,28,TEXT,true);
        String[] scopes={"Everything","Live TV","Movies","Series"};
        EditText q=input("Search titles, channels, numbers or languages",value,30,124,900);
        for(int j=0;j<scopes.length;j++){
            int pos=j;
            TextView b=button(scopes[j],423+128*j,74,123,36,()->find(onBack,q.getText().toString(),pos,0));
            if(j==scopeIndex){b.setTextColor(MINT);b.setBackground(shape(AQUA,9,MINT));}
        }
        TextView count=text("",31,173,890,30,14,FAINT,false);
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
        final boolean[] restoring={selected>0};
        Runnable refresh=()->{
            String term=q.getText().toString().trim();
            found.clear();
            if(scopeIndex<2)for(Item i:channels)if(term.isEmpty()||i.matches(term))found.add(i);
            found.addAll(remote);adapter.notifyDataSetChanged();
            String msg=term.isEmpty()?(scopeIndex<2?number(found.size())+" channels"+(partial?" loaded":""):"Enter a title to search"):
                found.isEmpty()&&status[0].isEmpty()?"No results":number(found.size())+" matches";
            count.setText(msg+status[0]+(partial&&scopeIndex<2?"     •     Loading channels":""));
            if(restoring[0]&&found.size()>selected){lv.requestFocus();lv.setSelection(selected);restoring[0]=false;}
        };
        updateRows=items->refresh.run();
        Runnable run=()->{
            int rev=++revision;String term=q.getText().toString().trim();
            boolean online=term.length()>=2&&scopeIndex!=1;
            status[0]=online?"    •    Checking the portal…":"";
            remote.clear();refresh.run();
            if(online)ui.postDelayed(()->{
                if(page!=mark||revision!=rev)return;
                pool.execute(()->{
                    Map<String,Item> matches=new LinkedHashMap<>();boolean failed=false;
                    for(String type:new String[]{MOVIE,SERIES}){
                        if(scopeIndex==2&&type.equals(SERIES))continue;
                        try{
                            if(owner.categories(type).isEmpty()&&type.equals(SERIES))continue;
                            for(Item it:owner.listing(type,"*",term,1).items){
                                if(scopeIndex==3&&MOVIE.equals(type)&&!isShow(it))continue;
                                matches.put(it.key(),it);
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
        redraw=()->find(onBack,q.getText().toString(),scopeIndex,lv.getSelectedItemPosition());
        hint("OK  Keyboard or select       ↓  Browse results       Back  Return");
    }
    static boolean isShow(Item i){
        JSONArray a=i.data.optJSONArray("series");
        String title=i.group.toUpperCase(Locale.ROOT);
        return SERIES.equals(i.type)||i.data.optInt("is_series")==1||a!=null&&a.length()>0||
            title.contains("SERIES")||title.contains("TV SHOW");
    }
    void details(Item item,Runnable parent){
        screen(parent,false);int mark=page;
        redraw=()->details(item,parent);returnTo=parent;
        fade(0xff102739,INK,0,63,MATCH,vh()-63,true);
        if(!item.art.isEmpty())art(item.art,601,80,296,410);
        text(item.group.toUpperCase(Locale.ROOT),39,95,530,30,16,MINT,true);
        text(item.name,37,132,541,62,37,TEXT,true);
        TextView about=text(item.description,39,198,530,95,17,SUB,false);
        about.setSingleLine(false);about.setMaxLines(4);
        boolean series=item.type.equals(SERIES)||item.data.optInt("is_series")==1||(item.data.optJSONArray("series")!=null&&item.data.optJSONArray("series").length()>0);
        if(!series){
            button(pref.getLong(scope+"position."+item.key()+".",0)>0?"▶   Resume":"▶   Watch now",39,310,180,48,()->play(item,"")).requestFocus();
        }else{
            about.setText("Loading episodes…");Portal p=portal;
            pool.execute(()->{
                List<Item> episodes=new ArrayList<>();
                try{
                    List<Item> seasons=item.data.optJSONArray("series")!=null&&item.data.optJSONArray("series").length()>0?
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
                    if(!episodes.isEmpty())rows(episodes,39,284,532,vh()-340,false,"episodes."+item.id,i->play(i,i.data.optString("episode",""))).requestFocus();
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
        if(!channels.isEmpty()&&!selecting&&pending==null&&(k==84||!(getCurrentFocus() instanceof EditText))){
            if(k==84||(ok&&event.isLongPress())){
                if(down&&!held){
                    held=ok;
                    search(browser!=null?browser::restore:!panes.isEmpty()?this::watching:this::home);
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
            if(k==82&&!selecting&&list.getSelectedItem() instanceof Item&&((Item)list.getSelectedItem()).live()){
                if(down&&event.getRepeatCount()==0)star((Item)list.getSelectedItem());return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }
}
