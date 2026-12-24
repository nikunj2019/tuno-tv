package tv.indi.player;

import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.*;
import com.bumptech.glide.Glide;
import static tv.indi.player.Portal.*;

/** Section navigation, catalog state and portal-backed browsing for the TV remote. */
abstract class Browse extends Showcase {
    static final String HOME="home",GUIDE="guide",SEARCH="search",FAV="@favorites",ALL="*";
    static final int PANEL=0xff19191e, FAINT=0xffa9a9b4, AQUA=0xff153f40;
    static final String[] SECTIONS={HOME,LIVE,MOVIE,SERIES,GUIDE,"mix",SEARCH,"settings"};
    static final String[] LABELS={"Home","Live TV","Movies","Series","Guide","Sports Mix","Search","Settings"};
    abstract void settings();
    abstract void observe(EditText field,Runnable run);
    abstract boolean syncing();
    final Map<String,Shelf> shelves=new HashMap<>();
    Browser browser;
    Shelf origin;
    Runnable returnTo;
    final Map<String,Integer> counts=new HashMap<>();
    final Map<String,Integer> byGroup=new HashMap<>();
    final Set<String> starredIds=new HashSet<>();
    boolean pausedSync;
    abstract void retrySync();
    void catalogReset(){
        shelves.clear();counts.clear();byGroup.clear();origin=null;returnTo=null;
        pausedSync=false;starredIds.clear();indexed(channels);
    }
    void indexed(List<Item> batch){
        for(Item i:batch){
            if(starred(i))starredIds.add(i.key());
            Integer n=byGroup.get(i.categoryId);
            byGroup.put(i.categoryId,n==null?1:n+1);
        }
    }
    @Override void clear(Runnable back){
        if(browser!=null)ui.removeCallbacks(browser.refreshGuide);
        super.clear(back);browser=null;
    }
    @Override void home(){
        release();origin=null;returnTo=null;showcase();
    }
    @Override void navigation(String active){
        final boolean home=HOME.equals(active);
        if(home){
            View gradient=new View(this);
            gradient.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xe0000000,0x80000000,0x00000000}));
            box(layer,gradient,0,0,MATCH,44);
            homeHeader(gradient);
        }
        ImageView icon=new ImageView(this);icon.setImageResource(R.drawable.indi);box(layer,icon,17,5,30,30);
        TextView brand=text("Indi TV",49,1,92,38,22,TEXT,true);
        brand.setLetterSpacing(-.04f);
        int x=151;
        int[] widths={65,72,73,66,64,100,80,79};
        for(int n=0;n<SECTIONS.length;n++){
            String k=SECTIONS[n];boolean selected=active.equals(k);
            if(!selected&&!available(k))continue;
            if(SEARCH.equals(k))x=651;
            TextView v=button(LABELS[n],x,4,widths[n],32,()->section(k));
            v.setTextSize(0,d(15));
            v.setPadding(0,0,0,0);
            if(home&&selected)homeTab(v);
            if(home)v.setOnKeyListener((view,key,event)->{
                if(key!=KeyEvent.KEYCODE_DPAD_DOWN)return false;
                if(event.getAction()==KeyEvent.ACTION_DOWN)homeContent();
                return true;
            });
            View underline=new View(this);
            underline.setBackground(shape(MINT,2,0));
            if(selected)box(layer,underline,x+widths[n]/2-12,38,24,3);
            View.OnFocusChangeListener state=(a,f)->{
                v.setTextColor(f?INK:selected?Color.WHITE:0xffd5d5d9);
                v.setTypeface(Typeface.create(selected||f?"sans-serif":"sans-serif-medium",selected||f?Typeface.BOLD:Typeface.NORMAL));
                v.setBackground(shape(f?Color.WHITE:0,7,0));
                underline.setVisibility(f?View.INVISIBLE:View.VISIBLE);
                v.animate().scaleX(f?1.035f:1).scaleY(f?1.035f:1).setDuration(110).start();
            };
            v.setOnFocusChangeListener(state);state.onFocusChange(v,v.hasFocus());
            x+=widths[n]+7;
        }
        TextClock clock=new TextClock(this);clock.setTextColor(0xffe1e1e4);clock.setTextSize(0,d(14));
        clock.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);box(layer,clock,840,1,96,38);
    }
    @Override boolean indexedFavorite(Item i){return starredIds.contains(i.key());}
    @Override void allLive(boolean intoChannels){
        Shelf s=shelf(LIVE);
        s.change(ALL);s.groupTerm="";s.query="";s.reset();
        browse(s,intoChannels,false);
    }
    @Override void playFromHome(Item i,Runnable parent){origin=null;returnTo=parent;play(i,"");}
    @Override void section(String tab){
        if(HOME.equals(tab)){home();return;}
        if(SEARCH.equals(tab)){search(browser==null?this::home:browser::restore);return;}
        if(!available(tab)){home();return;}
        release();origin=null;returnTo=null;
        if("mix".equals(tab)){mixer();return;}
        if("settings".equals(tab)){settings();return;}
        browse(shelf(tab),false,false);
    }
    Shelf shelf(String tab){
        Shelf s=shelves.get(tab);
        if(s==null){s=new Shelf(tab);shelves.put(tab,s);}
        return s;
    }
    @Override void openGroup(String kind,String id){
        Shelf s=shelf(kind);s.change(id);s.groupTerm="";
        if(!s.query.isEmpty()){s.query="";s.reset();}
        browse(s,true,false);
    }
    @Override void switcher(){
        Shelf s=shelf(LIVE);
        if(!panes.isEmpty()&&panes.get(0).item.live()){
            Item playing=panes.get(0).item;
            if(origin==null||!origin.tab.equals(LIVE)){
                s.change(ALL);s.query="";s.groupTerm="";
                s.position=Math.max(0,keyIndex(channels,playing));
            }else s.locate(playing);
        }
        browse(s,true,panes.size()==1&&panes.get(0).item.live());
    }
    void guideList(){section(GUIDE);}
    void browse(Shelf shelf,boolean inResults,boolean preview){
        new Browser(shelf,inResults,preview).show();
    }
    @Override List<Item> channelOrder(){
        if(origin!=null&&origin.live&&!origin.entries.isEmpty())return origin.entries;
        return channels;
    }
    @Override void leavePlayback(){
        Runnable r=returnTo;
        if(origin!=null&&!panes.isEmpty())origin.locate(panes.get(0).item);
        release();returnTo=null;origin=null;
        if(r!=null)r.run();else home();
    }
    static String number(int n){return String.format(Locale.US,"%,d",n);}
    static int keyIndex(List<Item> items,Item it){
        for(int i=0;i<items.size();i++)if(items.get(i).type.equals(it.type)&&items.get(i).id.equals(it.id))return i;
        return -1;
    }
    static final class Shelf {
        final String tab;
        final boolean live,guide;
        String kind,category=ALL,query="",groupTerm="";
        final LinkedHashMap<String,String> labels=new LinkedHashMap<>();
        final ArrayList<Item> entries=new ArrayList<>();
        final Set<String> ids=new HashSet<>();
        boolean initialized,more,ready,fromShows;
        int position,first,total=-1,next=1;
        Shelf(String tab){
            this.tab=tab;guide=GUIDE.equals(tab);live=guide||LIVE.equals(tab);kind=live?LIVE:tab;
        }
        void reset(){position=first=0;entries.clear();ids.clear();total=-1;next=1;more=ready=false;}
        void change(String id){if(!category.equals(id)){category=id;query="";reset();}}
        void locate(Item item){int p=keyIndex(entries,item);if(p>=0)position=p;}
        String title(){String label=labels.get(category);return label==null?"Browse":label;}
    }
    static String initials(String name){
        String clean=name.replaceAll("[^\\p{L}\\p{N} ]"," ").trim();
        if(clean.isEmpty())return "TV";
        String[] words=clean.split(" +");
        return (words.length>1?words[0].substring(0,1)+words[1].substring(0,1):clean.substring(0,Math.min(clean.length(),3))).toUpperCase(Locale.ROOT);
    }
    int rowStep(int height,int preferred){return height/Math.max(1,Math.round((float)height/preferred));}
    StateListDrawable rowBg(int steady){
        StateListDrawable b=new StateListDrawable();
        b.addState(new int[]{android.R.attr.state_selected},shape(0xff194044,8,MINT));
        b.addState(new int[]{android.R.attr.state_pressed},shape(0xff194044,8,MINT));
        b.addState(new int[]{},shape(steady,8,0));return b;
    }
    void styleList(ListView lv){
        lv.setDivider(null);lv.setDividerHeight(0);lv.setSelector(new ColorDrawable(0));
        lv.setVerticalScrollBarEnabled(false);lv.setCacheColorHint(0);lv.setOverScrollMode(View.OVER_SCROLL_NEVER);
    }
    void ime(EditText e,View target){
        e.setOnEditorActionListener((v,id,event)->{
            ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(e.getWindowToken(),0);
            target.requestFocus();return true;
        });
    }
    TextView lines(String title,int x,int y,int w,int h,int size,int color,int max,boolean bold){
        TextView v=text(title,x,y,w,h,size,color,bold);
        v.setSingleLine(false);v.setMaxLines(max);v.setGravity(Gravity.START|Gravity.TOP);return v;
    }
    /** One displayed section. Callbacks only publish into the current screen and request. */
    final class Browser {
        final Shelf s;
        final Portal source=portal;
        final boolean preview;
        final List<String> visible=new ArrayList<>();
        final Set<String> programRequests=new HashSet<>();
        final Runnable refreshGuide=new Runnable(){
            @Override public void run(){
                if(!valid())return;
                if(front){
                    programRequests.clear();
                    cards.notifyDataSetChanged();
                    if(highlight!=null)updateSide(highlight);
                }
                ui.postDelayed(this,30000);
            }
        };
        ListView rail;
        AbsListView results;
        BaseAdapter options,cards;
        TextView title,subtitle,empty,now,next,logo,station,starButton,watchButton;
        final HomePrefs prefs=new HomePrefs(pref,scope);
        final int density=prefs.density();
        final Set<String> pinned=prefs.pinned(),preferred=prefs.preferred();
        static final int SIDE=550, WIDE=390, TOP=52, PREVIEW_H=219;
        int bottom;
        boolean withRail;
        boolean hasGroups(){
            if(s.live)return !source.groups.isEmpty()||!starredIds.isEmpty();
            if(s.initialized)return s.labels.size()>1||!s.labels.containsKey(ALL);
            // A usable ungrouped catalog has no need for group search or an
            // otherwise empty sidebar. Keep the full width for actual titles.
            if(library==null||library.source!=source||library.items(s.tab).isEmpty())return true;
            Map<String,String> groups=library.groups.get(s.tab);
            return groups==null||!groups.isEmpty();
        }
        boolean split(){return s.live&&!s.guide;}
        int selectedPosition(int row){
            if(row<0||s.entries.isEmpty())return -1;
            return Math.min(s.entries.size()-1,row*cols+(s.position%cols));
        }
        void selectColumn(int p){
            if(p<0||p>=s.entries.size())return;
            s.position=p;expandRow();
        }
        void expandRow(){
            if(s.live)return;
            for(int j=0;j<results.getChildCount();j++){
                View row=results.getChildAt(j);
                if(row instanceof PosterRow)((PosterRow)row).highlight();
            }
        }
        ImageView art;
        FrameLayout scene;
        EditText filter,query;
        int ticket,mark,step,railStep,cols=1;
        boolean into,loading;
        Item highlight;
        boolean retryPage,filteredPage;
        final List<TextView> similar=new ArrayList<>();
        TextView similarTitle;
        void message(String value){
            empty.setText(value);empty.setVisibility(value.isEmpty()?View.GONE:View.VISIBLE);
        }
        Browser(Shelf s,boolean focus,boolean preview){this.s=s;this.into=focus;this.preview=preview;}
        boolean valid(){return browser==this&&page==mark&&source==portal;}
        void restore(){browse(s,true,preview&&!panes.isEmpty());}
        void show(){
            clear(()->{
                if(preview){watching();return;}
                if(!s.query.isEmpty()){query.setText("");return;}
                if(!s.groupTerm.isEmpty()){filter.setText("");return;}
                if(withRail&&results.hasFocus()){focusCategory();return;}
                home();
            });
            browser=this;mark=page;redraw=()->browse(s,results.hasFocus(),preview);
            layer.setBackgroundColor(preview?0:INK);
            if(preview)previewFrame();
            navigation(s.tab);
            withRail=hasGroups();
            if(!withRail)into=true;
            bottom=vh()-46;
            if(split())recentStrip();
            int height=bottom-123,railHeight=bottom-98;
            int railWidth=split()?180:195;
            int left=!withRail?19:split()?212:227;
            int w=(split()?SIDE-14:940)-left;
            filter=input("Find a group",s.groupTerm,19,TOP,railWidth);
            filter.setTextSize(0,d(15));filter.getLayoutParams().height=d(38);
            rail=new ListView(Browse.this);styleList(rail);
            railStep=rowStep(railHeight,42+density*4);
            options=new Categories();rail.setAdapter(options);box(layer,rail,19,98,railWidth,railHeight);
            if(!withRail){filter.setVisibility(View.GONE);rail.setVisibility(View.GONE);}
            rail.setOnItemClickListener((a,v,p,id)->{if(p>=0&&p<visible.size())activate(visible.get(p),true);});
            rail.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
                public void onNothingSelected(AdapterView<?> a){}
                public void onItemSelected(AdapterView<?> a,View v,int p,long id){
                    if(!rail.hasFocus()||p<0||p>=visible.size())return;
                    String chosen=visible.get(p);
                    ui.postDelayed(()->{if(valid()&&rail.hasFocus()&&rail.getSelectedItemPosition()==p&&p<visible.size()&&chosen.equals(visible.get(p)))activate(chosen,false);},260);
                }
            });
            rail.setOnKeyListener((v,k,e)->{
                if(k!=KeyEvent.KEYCODE_DPAD_RIGHT)return false;
                int p=rail.getSelectedItemPosition();
                if(e.getAction()==0&&p>=0&&p<visible.size())activate(visible.get(p),true);return true;
            });
            if(split()){
                title=text("",left+1,93,w-117,27,16,TEXT,true);
                subtitle=text("",left+w-115,93,114,27,12,FAINT,false);
                subtitle.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
                query=input("Search channels",s.query,left,TOP,w);
            }else{
                title=text("",left+2,49,w-249,38,23,TEXT,true);
                subtitle=text("",left+3,85,w-246,24,14,FAINT,false);
                query=input(s.live?"Search channels":"Search this group",s.query,710,58,230);
            }
            query.setTextSize(0,d(15));query.getLayoutParams().height=d(38);
            ListView lv=new ListView(Browse.this);styleList(lv);results=lv;
            if(s.live){
                step=rowStep(height,(s.guide?54:53)+density*5);
                if(split())side();
            }else{
                // Keep a whole selection row in view while letting the focused
                // poster expand inline. Row positions are mapped back to items.
                cols=(withRail?5:7)-density;
                step=height/Math.max(2,Math.round(height/(188f+density*24)));
                results.setOnFocusChangeListener((v,f)->expandRow());
            }
            cards=new Content();results.setAdapter(cards);
            box(layer,results,left,123,w,height);
            results.getLayoutParams().height=d(step)*Math.max(1,Math.round((float)height/step));
            rail.getLayoutParams().height=d(railStep)*Math.max(1,Math.round((float)railHeight/railStep));
            empty=lines("",left+7,142,w-14,114,16,SUB,4,false);
            empty.setVisibility(View.GONE);
            empty.setOnClickListener(v->{if(!loading){if(!s.initialized)loadGroups();else if(retryPage)fetch();else reload();}});
            subtitle.setOnClickListener(v->retryFailed());
            subtitle.setOnFocusChangeListener((v,f)->v.setBackground(shape(f?AQUA:0,6,f?MINT:0)));
            results.setOnItemClickListener((a,v,p,id)->choose(selectedPosition(p)));
            results.setOnItemLongClickListener((a,v,p,id)->{
                if(valid())search(this::restore);return true;
            });
            results.setOnKeyListener((v,k,e)->{
                int p=selectedPosition(results.getSelectedItemPosition());
                if(k==KeyEvent.KEYCODE_DPAD_LEFT&&(s.live||p%cols==0)){
                    if(e.getAction()==0)focusCategory();return true;
                }
                if(!s.live&&p>=0&&(k==21||k==22)){
                    if(e.getAction()==0){
                        if(k==21)selectColumn(p-1);
                        else if(p%cols+1<cols)selectColumn(p+1);
                    }
                    return true;
                }
                if(split()&&k==22&&p>=0){
                    if(e.getAction()==0)watchButton.requestFocus();return true;
                }
                if(k==82&&s.live&&p>=0&&p<s.entries.size()){
                    if(e.getAction()==0&&e.getRepeatCount()==0)favorite(s.entries.get(p));return true;
                }
                if(k==20&&e.getAction()==0&&p>=s.entries.size()-cols&&s.more&&!loading)fetch();
                return false;
            });
            results.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
                public void onNothingSelected(AdapterView<?> a){}
                public void onItemSelected(AdapterView<?> a,View v,int p,long id){
                    int pos=selectedPosition(p);
                    if(!valid()||pos<0)return;
                    s.position=pos;
                    if(s.live)updateSide(s.entries.get(pos));else expandRow();
                }
            });
            results.setOnScrollListener(new AbsListView.OnScrollListener(){
                public void onScrollStateChanged(AbsListView v,int state){}
                public void onScroll(AbsListView v,int first,int n,int count){
                    if(!valid()||n==0||count==0)return;
                    s.first=first;
                    if(first+n>=count-1&&s.more&&!loading)ui.post(()->{if(valid()&&s.more&&!loading)fetch();});
                    if(s.live)ui.postDelayed(()->{
                        if(!valid()||results.getFirstVisiblePosition()!=first)return;
                        for(int p=first;p<Math.min(s.entries.size(),first+n);p++){
                            Item i=s.entries.get(p);
                            if(!i.guideFresh()&&programRequests.add(i.key()))
                                epg(i,()->{if(valid()){cards.notifyDataSetChanged();if(i==highlight)updateSide(i);}});
                        }
                    },280);
                }
            });
            ime(filter,rail);ime(query,results);
            observe(filter,()->{s.groupTerm=filter.getText().toString().trim();filterRail();});
            observe(query,()->{
                String term=query.getText().toString().trim();
                if(s.query.equals(term))return;
                s.query=term;int job=++ticket;
                s.reset();loading=false;cards.notifyDataSetChanged();message("Searching…");updateSide(null);
                ui.postDelayed(()->{if(valid()&&ticket==job&&s.initialized)reload();},220);
            });
            if(s.live)keys("←",withRail?"Groups":"Search","OK","Watch","Menu","Favorite","Hold OK","Search","Back",preview?"Video":"Return");
            else keys("←",withRail?"Groups":"Search","OK","Details","Hold OK","Search","Back","Return");
            if(s.live){liveLabels();loaded();ui.postDelayed(refreshGuide,30000);}
            else if(s.initialized)loaded();
            else loadGroups();
        }
        void liveLabels(){
            s.labels.clear();s.labels.put(ALL,"All channels");
            if(!starredIds.isEmpty())s.labels.put(FAV,"Favorites");
            addGroups(source.groups);
        }
        void previewFrame(){
            Pane pane=panes.get(0);
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dx(SIDE+WIDE)-dx(SIDE),d(PREVIEW_H));
            lp.leftMargin=dx(SIDE);lp.topMargin=d(TOP);pane.frame.setLayoutParams(lp);
            pane.applyFit(false);pane.frame.setVisibility(View.VISIBLE);
            // The video container already has an opaque black root behind it.
            // Only this one playing surface is resized. Channel focus never tunes a stream.
        }
        void addGroups(Map<String,String> data){
            for(int rank=0;rank<=2;rank++)for(Map.Entry<String,String> entry:data.entrySet()){
                String key=entry.getKey();
                int order=pinned.contains(Portal.groupKey(s.kind,key))?0:
                    preferred.contains(Grouping.family(entry.getValue()))?1:2;
                if(order!=rank)continue;
                // Keep server groups during pagination. A portal that only
                // supplies category IDs on scoped requests retains its rail.
                if(s.live&&!syncing()&&!byGroup.isEmpty()&&!byGroup.containsKey("")&&!byGroup.containsKey(key)
                    &&!(s.category.equals(key)&&s.ready&&!s.entries.isEmpty()))continue;
                s.labels.put(key,entry.getValue());
            }
        }
        void loadGroups(){
            title.setText(s.tab.equals(MOVIE)?"Movies":"Series");message("Loading groups…");
            boolean emptySeries=library!=null&&library.source==source&&library.items(SERIES).isEmpty();
            pool.execute(()->{
                try{
                    Map<String,String> data;
                    boolean fallback=false;
                    try{data=source.categories(s.tab);}
                    catch(Exception e){if(!SERIES.equals(s.tab))throw e;data=Collections.emptyMap();}
                    if(data.isEmpty()&&SERIES.equals(s.tab)&&(!source.canList(SERIES)||emptySeries)){
                        Map<String,String> shows=new LinkedHashMap<>();
                        for(Map.Entry<String,String> row:source.categories(MOVIE).entrySet()){
                            if(Grouping.shows(row.getValue()))shows.put(row.getKey(),row.getValue());
                        }
                        if(!shows.isEmpty()){data=shows;fallback=true;}
                    }
                    Map<String,String> map=data;boolean viaMovies=fallback;
                    later(mark,()->{
                        s.fromShows=viaMovies;
                        if(viaMovies)s.kind=MOVIE;else s.labels.put(ALL,s.tab.equals(MOVIE)?"All movies":"All series");
                        addGroups(map);loaded();
                    });
                }catch(Exception e){later(mark,()->{message("Groups unavailable. Select to retry.");empty.setFocusable(true);empty.requestFocus();});}
            });
        }
        void loaded(){
            s.initialized=true;
            if(!s.labels.containsKey(s.category))s.change(s.labels.keySet().iterator().next());
            filterRail();
            if(!into&&!filter.hasFocus()&&!query.hasFocus())rail.requestFocus();
            if(s.ready&&!local()){render(true);}else reload();
        }
        void filterRail(){
            visible.clear();
            String term=s.groupTerm.toLowerCase(Locale.ROOT);
            for(Map.Entry<String,String> g:s.labels.entrySet())if(g.getValue().toLowerCase(Locale.ROOT).contains(term))visible.add(g.getKey());
            options.notifyDataSetChanged();
            rail.setSelection(Math.max(0,visible.indexOf(s.category)));
            if(visible.isEmpty()){subtitle.setText("No groups found");}
            else if(s.initialized)status();
        }
        void focusCategory(){
            if(!withRail||visible.isEmpty()){query.requestFocus();return;}
            rail.requestFocus();
            int p=visible.indexOf(s.category);
            if(p>=0)rail.setSelection(p);
        }
        void focusItems(int p){
            // An explicit category click commits to the list. Exit touch mode
            // here so the first remote key acts on the highlighted item.
            if(results.isInTouchMode())results.requestFocusFromTouch();
            else results.requestFocus();
            s.position=Math.max(0,p);results.setSelection(s.position/cols);
            into=false;
        }
        void activate(String id,boolean enter){
            into=enter;
            if(retryPage&&id.equals(s.category)&&enter){retryFailed();return;}
            if(!id.equals(s.category)){
                s.change(id);query.setText("");options.notifyDataSetChanged();reload();
            }else if(enter&&!s.entries.isEmpty()){focusItems(s.position);}
            else if(enter&&!loading)reload();
        }
        boolean local(){return s.live&&(ALL.equals(s.category)||FAV.equals(s.category)||(!syncing()&&byGroup.containsKey(s.category)));}
        void reload(){
            ticket++;loading=false;retryPage=false;s.more=false;
            if(local()){localList(true);return;}
            s.reset();cards.notifyDataSetChanged();updateSide(null);fetch();
        }
        void localList(boolean restore){
            s.entries.clear();
            for(Item i:channels){
                if(!ALL.equals(s.category)&&!(FAV.equals(s.category)?starred(i):s.category.equals(i.categoryId)))continue;
                if(s.query.isEmpty()||i.matches(s.query))s.entries.add(i);
            }
            s.total=s.entries.size();s.ready=true;render(restore);
        }
        void appended(List<Item> batch){
            options.notifyDataSetChanged();
            if(!s.initialized)return;
            if(s.live&&(!syncing()||!starredIds.isEmpty()&&!s.labels.containsKey(FAV))){
                liveLabels();
                if(!s.labels.containsKey(s.category)){s.change(ALL);ticket++;loading=false;}
                filterRail();
            }
            status();
            if(ALL.equals(s.category)||FAV.equals(s.category)){
                if(s.live)localList(false);
            }else if(s.live&&!syncing()&&!loading&&byGroup.containsKey(s.category)){
                Item i=s.position<s.entries.size()?s.entries.get(s.position):null;
                s.more=false;localList(false);if(i!=null){s.locate(i);results.setSelection(s.position);}
            }
        }
        void fetch(){
            if(loading)return;
            loading=true;retryPage=filteredPage=false;int version=++ticket,n=s.next;
            String group=s.category,kind=s.kind,q=s.query;
            status();if(s.entries.isEmpty())message("Loading…");
            pool.execute(()->{
                try{
                    // A locally hidden group can fill a whole provider page.
                    // Advance past a short run, then ask before fetching more.
                    int pageNo=n;
                    Portal.Page response=source.listing(kind,group,q,pageNo);
                    while(response.items.isEmpty()&&response.hasMore&&pageNo<n+3&&!source.closed){
                        response=source.listing(kind,group,q,++pageNo);
                    }
                    final Portal.Page batch=response;
                    final int after=pageNo+1;
                    later(mark,()->{
                        if(ticket!=version)return;
                        loading=false;int added=0;
                        for(Item i:batch.items)if(s.ids.add(i.key())){s.entries.add(i);added++;}
                        s.next=after;s.total=batch.total;s.ready=true;
                        s.more=batch.hasMore&&added>0;
                        filteredPage=retryPage=batch.hasMore&&batch.items.isEmpty();
                        if(q.isEmpty()&&s.total>=0)counts.put(kind+group,s.total);
                        if(!batch.hasMore&&s.entries.isEmpty()&&q.isEmpty()&&!ALL.equals(group)&&s.labels.size()>1){
                            s.labels.remove(group);s.change(s.labels.keySet().iterator().next());
                            filter.setText("");filterRail();reload();return;
                        }
                        render(n==1||s.entries.size()==added);
                    });
                }catch(Exception ex){
                    later(mark,()->{
                        if(ticket!=version)return;
                        loading=false;s.more=false;retryPage=true;s.ready=false;status();
                        if(s.entries.isEmpty())message("Couldn’t load this group. Select it again to retry.");
                        else subtitle.setText("Select to retry loading more");
                    });
                }
            });
        }
        void render(boolean restore){
            status();cards.notifyDataSetChanged();options.notifyDataSetChanged();
            if(s.entries.isEmpty()){
                message(retryPage?"Select to check the next page, or choose a group.":!s.query.isEmpty()?"No matches in this group":FAV.equals(s.category)?"Press Menu on a channel to add it here.":"No available titles in this group.");
                updateSide(null);return;
            }
            message("");
            if(restore){
                int p=Math.min(s.entries.size()-1,s.position);s.position=p;
                if(into)focusItems(p);else results.setSelection(p/cols);
                updateSide(s.entries.get(p));
            }else if(highlight==null)updateSide(s.entries.get(0));
        }
        void retryFailed(){
            if(retryPage&&!loading)fetch();
            else if(pausedSync&&s.live){retrySync();status();}
        }
        void status(){
            title.setText(s.title());
            String noun=s.live?"channels":s.tab.equals(MOVIE)?"titles":"shows";
            String count=number(s.total>=0?s.total:s.entries.size());
            String copy=loading&&s.entries.isEmpty()?"Loading…":count+" "+(s.query.isEmpty()?noun:"matches");
            if(s.live&&syncing()&&ALL.equals(s.category))copy+=" loaded";
            else if(s.fromShows)copy+="    •    From Video Club";
            if(s.guide)copy+="    •    Now and next";
            if(s.live&&pausedSync)copy+="    •    Sync paused. Select to retry";
            subtitle.setFocusable(retryPage||s.live&&pausedSync);
            if(split()&&pausedSync)copy="Retry sync";
            subtitle.setText(retryPage?filteredPage?"Load more":"Retry loading":copy);
        }
        void choose(int p){
            if(p<0||p>=s.entries.size())return;
            Item i=s.entries.get(p);s.position=p;origin=s;
            returnTo=()->browse(s,true,false);
            if(i.live()){
                if(preview&&i.key().equals(panes.get(0).item.key()))watching();else play(i,"");
            }else details(i,returnTo);
        }
        void favorite(Item i){
            star(i);
            boolean showFavorites=!starredIds.isEmpty();
            if(withRail!=hasGroups()){restore();return;}
            if(s.labels.containsKey(FAV)!=showFavorites){
                liveLabels();
                if(FAV.equals(s.category)&&starredIds.isEmpty())s.change(ALL);
                filterRail();
            }
            if(FAV.equals(s.category)||ALL.equals(s.category)){
                s.position=Math.max(0,Math.min(s.position,s.entries.size()-1));localList(true);
            }else{
                cards.notifyDataSetChanged();options.notifyDataSetChanged();updateSide(i);
            }
        }
        GradientDrawable tint(Item i){
            int[] tones={0xff16576a,0xff24366a,0xff472e68,0xff7b3d3a,0xff135552,0xff69442f,0xff50253e};
            GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{tones[(i.name.hashCode()&0x7fffffff)%tones.length],0xff12121a});
            g.setCornerRadius(d(9));return g;
        }
        void recentStrip(){
            List<Item> history=recentChannels();
            if(history.size()<2)return;
            int n=Math.min(5,history.size());
            bottom-=107;
            text("Recently watched",19,bottom+5,620,28,18,TEXT,true);
            for(int j=0;j<n;j++){
                Item i=history.get(j);int x=19+930*j/n,w=930/n-9,y=bottom+36;
                FrameLayout card=new FrameLayout(Browse.this);card.setBackground(tint(i));card.setClipToOutline(true);
                box(layer,card,x,y,w,70);
                int topicId=topic(i);
                if(topicId>=0){
                    card.addView(new Art(topicId),MATCH,MATCH);
                    View veil=new View(Browse.this);
                    veil.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{0xca050509,0xad07070a,0x7207070a}));
                    card.addView(veil,MATCH,MATCH);
                }
                if(!i.art.isEmpty()){
                    ImageView icon=new ImageView(Browse.this);
                    icon.setScaleType(ImageView.ScaleType.FIT_CENTER);icon.setPadding(d(7),d(8),d(4),d(8));
                    card.addView(icon,dx(54),MATCH);
                    Glide.with(Browse.this).load(i.art).fitCenter().into(icon);
                }
                LinearLayout copy=new LinearLayout(Browse.this);copy.setOrientation(LinearLayout.VERTICAL);
                copy.setPadding(dx(i.art.isEmpty()?12:59),0,d(7),0);copy.setGravity(Gravity.CENTER_VERTICAL);
                copy.addView(label(i.name,15,TEXT,true),MATCH,d(24));
                copy.addView(label(i.now.isEmpty()?i.group:i.now,12,SUB,false),MATCH,d(21));
                card.addView(copy,MATCH,MATCH);
                card.setFocusable(true);card.setOnFocusChangeListener((v,f)->card.setForeground(f?shape(0,9,Color.WHITE):null));
                card.setOnClickListener(v->{
                    if(!valid()||!source.allowed(i))return;
                    if(preview&&panes.get(0).item.equals(i)){watching();return;}
                    origin=null;returnTo=()->browse(s,true,false);play(i,"");
                });
            }
        }
        void side(){
            if(!preview){
                scene=new FrameLayout(Browse.this);scene.setClipToOutline(true);
                box(layer,scene,SIDE,TOP,WIDE,PREVIEW_H);
                scene.setOnClickListener(v->{if(highlight!=null)choose(s.position);});scene.setFocusable(false);
                logo=label("",26,TEXT,true);logo.setGravity(Gravity.CENTER);
                art=new ImageView(Browse.this);art.setScaleType(ImageView.ScaleType.FIT_CENTER);
                art.setPadding(d(6),d(5),d(6),d(5));
            }else{
                View hit=new View(Browse.this);box(layer,hit,SIDE,TOP,WIDE,PREVIEW_H);
                hit.setOnClickListener(v->watching());hit.setFocusable(false);
                TextView live=text("LIVE",SIDE+10,TOP+10,47,22,13,TEXT,true);
                live.setGravity(Gravity.CENTER);live.setBackground(shape(0xffcf2031,4,0));
                TextView playing=text("  PLAYING    "+panes.get(0).item.name,SIDE,TOP+PREVIEW_H-29,WIDE,29,14,TEXT,true);
                playing.setBackgroundColor(0xaf070e18);playing.setOnClickListener(v->watching());playing.setFocusable(false);
            }
            station=text("",SIDE,277,WIDE,26,19,TEXT,true);
            now=text("",SIDE,305,WIDE,22,15,MINT,true);
            next=text("",SIDE,328,WIDE,20,14,SUB,false);
            watchButton=button("▶   Watch",SIDE,354,116,34,()->{if(highlight!=null)choose(s.position);});
            watchButton.setOnKeyListener((v,k,e)->{
                if(k!=KeyEvent.KEYCODE_DPAD_LEFT)return false;
                if(e.getAction()==0)focusItems(s.position);
                return true;
            });
            starButton=button("☆   Favorite",SIDE+125,354,130,34,()->{if(highlight!=null)favorite(highlight);});
            if(available("mix"))button("Sports Mix",SIDE+264,354,126,34,()->section("mix"));
            int room=(bottom-428)/46;
            if(room>0){
                similarTitle=text("More in this group",SIDE,396,WIDE,29,16,TEXT,true);
                for(int j=0;j<room;j++){
                    TextView b=button("",SIDE,428+46*j,WIDE,39,()->{});
                    b.setGravity(Gravity.CENTER_VERTICAL);b.setPadding(d(12),0,d(8),0);
                    b.setTextSize(0,d(14));
                    b.setOnClickListener(v->{if(v.getTag() instanceof Integer)choose((Integer)v.getTag());});
                    similar.add(b);
                }
            }
            updateSide(null);
        }
        void updateSide(Item i){
            if(station==null)return;
            boolean changed=i!=highlight;
            highlight=i;station.setText(i==null?"":i.name);
            now.setText(i==null?"":i.now.isEmpty()?i.group:"Now    "+i.now);
            next.setText(i==null?"":i.next.isEmpty()?(i.now.isEmpty()?"":i.group):"Next    "+i.next);
            starButton.setVisibility(i==null?View.INVISIBLE:View.VISIBLE);
            watchButton.setVisibility(starButton.getVisibility());
            if(similarTitle!=null){
                int n=0;
                if(i!=null)for(int ix=0;ix<s.entries.size()&&n<similar.size();ix++){
                    Item other=s.entries.get(ix);
                    if(!i.categoryId.equals(other.categoryId)||i.equals(other))continue;
                    TextView b=similar.get(n++);b.setVisibility(View.VISIBLE);
                    b.setText(other.num+"    "+other.name+(other.now.isEmpty()?"":"    •    "+other.now));b.setTag(ix);
                }
                similarTitle.setVisibility(n==0?View.INVISIBLE:View.VISIBLE);
                while(n<similar.size())similar.get(n++).setVisibility(View.INVISIBLE);
            }
            if(i==null){if(scene!=null)scene.setVisibility(View.INVISIBLE);return;}
            starButton.setText(starred(i)?"★   Saved":"☆   Favorite");
            if(scene!=null&&changed){
                scene.setVisibility(View.VISIBLE);scene.removeAllViews();
                scene.setBackground(tint(i));scene.setContentDescription("Watch "+i.name);
                int index=topic(i);
                if(index>=0){
                    scene.addView(new Art(index),MATCH,MATCH);
                    View tint=new View(Browse.this);
                    tint.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0,0,0x13000000,0x95000000}));
                    scene.addView(tint,MATCH,MATCH);
                }
                int gravity=index>=0?Gravity.BOTTOM|Gravity.START:Gravity.CENTER;
                FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dx(index>=0?102:176),d(index>=0?55:100),gravity);
                if(index>=0){lp.leftMargin=dx(13);lp.bottomMargin=d(12);}
                logo.setBackground(index>=0?shape(0xbc0a0c11,7,0):null);
                scene.addView(logo,lp);scene.addView(art,new FrameLayout.LayoutParams(lp));
                logo.setText(initials(i.name));Glide.with(Browse.this).clear(art);art.setImageDrawable(null);
                if(!i.art.isEmpty()){
                    Glide.with(Browse.this).load(i.art).fitCenter().into(
                        new com.bumptech.glide.request.target.DrawableImageViewTarget(art){
                            @Override protected void setResource(Drawable d){
                                super.setResource(d);
                                if(d!=null&&valid()&&i==highlight)logo.setText("");
                            }
                        });
                }
            }
            if(!i.guideFresh()&&programRequests.add(i.key()))ui.postDelayed(()->{
                if(valid()&&highlight==i)epg(i,()->{if(valid()&&i==highlight){updateSide(i);cards.notifyDataSetChanged();}});
                else programRequests.remove(i.key());
            },200);
        }
        final class Categories extends BaseAdapter {
            public int getCount(){return visible.size();}
            public String getItem(int p){return visible.get(p);}
            public long getItemId(int p){return p;}
            public View getView(int p,View old,ViewGroup parent){
                String id=getItem(p);boolean active=s.category.equals(id);
                LinearLayout r=(LinearLayout)old;
                if(r==null){
                    r=new LinearLayout(Browse.this);r.setGravity(Gravity.CENTER_VERTICAL);
                    r.setPadding(d(9),0,d(9),0);
                    r.setLayoutParams(new AbsListView.LayoutParams(MATCH,d(railStep)));
                    r.addView(label("",14,TEXT,true),new LinearLayout.LayoutParams(0,MATCH,1));
                    TextView t=label("",12,SUB,false);t.setGravity(Gravity.CENTER);r.addView(t,WRAP,d(23));
                }
                r.setBackground(rowBg(active?AQUA:0));
                TextView name=(TextView)r.getChildAt(0),count=(TextView)r.getChildAt(1);
                String value=s.labels.get(id);name.setText(value);
                name.setTextColor(active?MINT:0xffd6dfeb);name.setTypeface(Typeface.create("sans-serif",active?Typeface.BOLD:Typeface.NORMAL));
                if(value.length()>15){name.setSingleLine(false);name.setMaxLines(2);name.setTextSize(0,d(13));}
                else{name.setSingleLine(true);name.setTextSize(0,d(14));}
                Integer n=counts.get(s.kind+id);
                if(s.live){
                    if(FAV.equals(id))n=starredIds.size();
                    else if(!syncing())n=ALL.equals(id)?Integer.valueOf(channels.size()):byGroup.get(id);
                }
                String pin=pinned.contains(Portal.groupKey(s.kind,id))?"  ★":"";
                count.setText(pin+(n==null?"":"  "+number(n)));count.setTextColor(active?MINT:FAINT);
                return r;
            }
        }
        // A virtualized grid of whole rows. The selected poster grows into
        // detail space in its own row, so adjacent titles stay selectable.
        final class PosterRow extends LinearLayout {
            int first;
            PosterRow(){
                super(Browse.this);setBaselineAligned(false);
                setLayoutParams(new AbsListView.LayoutParams(MATCH,d(step)));
                setPadding(0,d(3),0,d(5));
                for(int j=0;j<cols;j++){
                    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,MATCH,1);
                    if(j>0)lp.leftMargin=dx(8);
                    addView(new PosterTile(),lp);
                }
            }
            void bind(int position){
                first=position*cols;
                for(int j=0;j<cols;j++)((PosterTile)getChildAt(j)).bind(first+j);
                highlight();
            }
            void highlight(){
                for(int j=0;j<cols;j++){
                    PosterTile t=(PosterTile)getChildAt(j);
                    boolean open=first+j==s.position&&t.getVisibility()==VISIBLE;
                    t.expand(open,open&&results.hasFocus());
                }
            }
        }
        final class PosterTile extends FrameLayout{
            final ImageView poster=new ImageView(Browse.this);
            final TextView caption=label("",14,TEXT,true),name=label("",18,TEXT,true),
                meta=label("",13,MINT,true),summary=label("",13,SUB,false),action=label("",13,INK,true);
            final LinearLayout info=new LinearLayout(Browse.this);
            int index;Item bound;
            boolean expanded;
            PosterTile(){
                super(Browse.this);setClipToOutline(true);
                poster.setScaleType(ImageView.ScaleType.CENTER_CROP);addView(poster,MATCH,MATCH);
                caption.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0,0xbb050509,0xf9050509}));
                caption.setPadding(d(7),d(8),d(5),d(6));caption.setGravity(Gravity.BOTTOM|Gravity.START);
                caption.setSingleLine(false);caption.setMaxLines(2);
                addView(caption,new FrameLayout.LayoutParams(MATCH,d(58),Gravity.BOTTOM));
                info.setOrientation(LinearLayout.VERTICAL);info.setGravity(Gravity.CENTER_VERTICAL);info.setVisibility(GONE);
                name.setSingleLine(false);name.setMaxLines(2);info.addView(name,MATCH,WRAP);
                info.addView(meta,MATCH,d(25));
                summary.setSingleLine(false);summary.setMaxLines(step<170?1:2);
                info.addView(summary,MATCH,WRAP);
                action.setGravity(Gravity.CENTER);action.setBackground(shape(Color.WHITE,5,0));
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dx(104),d(27));lp.topMargin=d(10);
                info.addView(action,lp);addView(info,MATCH,MATCH);
                setOnClickListener(v->{if(valid()&&index<s.entries.size()&&s.entries.get(index)==bound)choose(index);});
                setOnLongClickListener(v->{if(valid())search(Browser.this::restore);return true;});
                setFocusable(false);
            }
            void bind(int p){
                index=p;
                Item i=p<s.entries.size()?s.entries.get(p):null;
                setVisibility(i==null?INVISIBLE:VISIBLE);
                if(i==null){
                    bound=null;Glide.with(Browse.this).clear(poster);return;
                }
                if(bound!=i){
                    bound=i;setBackground(tint(i));setContentDescription(i.name);
                    if(i.art.isEmpty()){Glide.with(Browse.this).clear(poster);poster.setImageDrawable(null);}
                    else Glide.with(Browse.this).load(i.art).centerCrop().into(poster);
                    caption.setText(i.name);name.setText(i.name);
                    String year=Portal.first(i.data,"year");
                    meta.setText((year.isEmpty()||year.equals("0")?"":year+"   ·   ")+i.group);
                    summary.setText(i.description.equals(year)?"":i.description);
                    summary.setVisibility(i.description.isEmpty()||i.description.equals(year)?GONE:VISIBLE);
                }
                long position=pref.getLong(scope+"position."+i.key()+".",0);
                action.setText(position>0?"Continue  ›":"Details  ›");
            }
            void expand(boolean open,boolean focused){
                setForeground(focused?shape(0,9,Color.WHITE):null);
                if(expanded==open&&!open)return;
                LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)getLayoutParams();
                float weight=open?2.8f:1f;
                if(lp.weight!=weight){lp.weight=weight;setLayoutParams(lp);}
                int width=open?dx(108):MATCH;
                if(poster.getLayoutParams().width!=width){
                    ViewGroup.LayoutParams artLp=poster.getLayoutParams();artLp.width=width;poster.setLayoutParams(artLp);
                }
                if(open)info.setPadding(bound.art.isEmpty()?d(15):dx(119),0,d(10),0);
                caption.setVisibility(open?GONE:VISIBLE);info.setVisibility(open?VISIBLE:GONE);
                if(!expanded&&open){
                    info.setAlpha(.4f);info.animate().alpha(1f).setDuration(120).start();
                }
                expanded=open;
            }
        }
        final class AirTime extends View{
            final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
            Item channel;
            AirTime(){super(Browse.this);}
            void bind(Item item){channel=item;invalidate();}
            @Override protected void onDraw(Canvas c){
                if(channel==null)return;
                long start=channel.startMs,end=channel.endMs,now=System.currentTimeMillis();
                if(end<=start||now<start||now>=end)return;
                float w=getWidth(),h=getHeight();
                pen.setColor(0x66747484);c.drawRoundRect(0,0,w,h,h/2,h/2,pen);
                pen.setColor(isSelected()?0xff107a69:MINT);
                c.drawRoundRect(0,0,w*((now-start)/(float)(end-start)),h,h/2,h/2,pen);
            }
        }
        android.content.res.ColorStateList rowColors(int normal,int focused){
            return new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_selected},{android.R.attr.state_pressed},{}},
                new int[]{focused,focused,normal});
        }
        final class ChannelRow extends LinearLayout {
            final ImageView icon=new ImageView(Browse.this);
            final TextView no=label("",13,MINT,true),channel=label("",16,TEXT,true),
                program=label("",13,FAINT,false),current=label("",14,MINT,false),upcoming=label("",14,SUB,false);
            final AirTime progress=new AirTime();
            ChannelRow(){
                super(Browse.this);setGravity(Gravity.CENTER_VERTICAL);setBaselineAligned(false);
                setLayoutParams(new AbsListView.LayoutParams(MATCH,d(step)));
                setPadding(d(7),0,d(8),0);
                StateListDrawable bg=new StateListDrawable();
                bg.addState(new int[]{android.R.attr.state_selected},shape(Color.WHITE,7,0));
                bg.addState(new int[]{android.R.attr.state_pressed},shape(0xffbbebdf,7,0));
                bg.addState(new int[]{},shape(INK,7,0));setBackground(bg);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                icon.setPadding(d(1),d(4),d(7),d(4));addView(icon,dx(44),d(step-5));
                no.setTextColor(rowColors(MINT,0xff125448));addView(no,dx(51),MATCH);
                LinearLayout body=new LinearLayout(Browse.this);body.setOrientation(LinearLayout.VERTICAL);
                body.setGravity(Gravity.CENTER_VERTICAL);
                channel.setTextColor(rowColors(TEXT,INK));program.setTextColor(rowColors(FAINT,0xff34343a));
                body.addView(channel,MATCH,d(21));body.addView(program,MATCH,d(18));
                addView(body,new LinearLayout.LayoutParams(0,MATCH,1));
                if(s.guide){
                    current.setTextColor(rowColors(MINT,0xff125448));upcoming.setTextColor(rowColors(SUB,INK));
                    for(TextView txt:new TextView[]{current,upcoming}){
                        txt.setSingleLine(false);txt.setMaxLines(2);txt.setPadding(d(6),0,0,0);
                        addView(txt,new LinearLayout.LayoutParams(0,MATCH,1));
                    }
                }else{
                    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dx(48),d(4));lp.leftMargin=d(6);
                    addView(progress,lp);
                }
            }
            void bind(Item i){
                no.setText((starred(i)?"★ ":"")+i.num);
                channel.setText(i.name);
                program.setText(s.guide||i.now.isEmpty()?i.group:i.now);
                icon.setVisibility(i.art.isEmpty()?GONE:VISIBLE);
                if(i.art.isEmpty()){Glide.with(Browse.this).clear(icon);icon.setImageDrawable(null);}
                else Glide.with(Browse.this).load(i.art).fitCenter().into(icon);
                if(s.guide){
                    current.setText(i.now.isEmpty()?"—":i.now);
                    upcoming.setText(i.next.isEmpty()?"—":i.next);
                }else{
                    progress.setVisibility(i.endMs>System.currentTimeMillis()&&i.startMs>0?VISIBLE:GONE);
                    progress.bind(i);
                }
            }
        }
        final class Content extends BaseAdapter{
            public int getCount(){return (s.entries.size()+cols-1)/cols;}
            public Item getItem(int p){return s.entries.get(p*cols);}
            public long getItemId(int p){return p;}
            public View getView(int p,View old,ViewGroup parent){
                if(!s.live){
                    PosterRow row=old instanceof PosterRow?(PosterRow)old:new PosterRow();
                    row.bind(p);return row;
                }
                ChannelRow row=old instanceof ChannelRow?(ChannelRow)old:new ChannelRow();
                row.bind(getItem(p));return row;
            }
        }
    }
}
