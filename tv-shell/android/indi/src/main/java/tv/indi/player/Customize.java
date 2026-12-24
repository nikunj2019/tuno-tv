package tv.indi.player;

import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.*;
import android.widget.*;
import java.util.*;
import static tv.indi.player.Portal.*;

/** Per-subscription preferences. Never add user choices to the portal's authorized groups. */
final class HomePrefs {
    static final List<String> DEFAULT = Collections.unmodifiableList(Arrays.asList(
        "continue","recent","favorites","live","movies","series","sports","frequent","groups"));
    private final SharedPreferences store;
    private final String prefix;
    HomePrefs(SharedPreferences prefs,String scope){store=prefs;prefix=scope+"home.";}
    private Set<String> read(String key){
        return new LinkedHashSet<>(store.getStringSet(prefix+key,Collections.emptySet()));
    }
    Set<String> preferred(){return read("preferred");}
    Set<String> pinned(){return read("pinned");}
    Set<String> hidden(){return read("hidden");}
    boolean family(){return store.getBoolean(prefix+"family",true);}
    int density(){return Math.max(-1,Math.min(1,store.getInt(prefix+"density",0)));}
    String startup(){return store.getString(prefix+"startup",store.getBoolean("auto",false)?"last":"home");}
    private List<String> order(){
        List<String> all=new ArrayList<>();
        for(String s:store.getString(prefix+"order","").split(","))
            if(DEFAULT.contains(s)&&!all.contains(s))all.add(s);
        for(String s:DEFAULT)if(!all.contains(s))all.add(s);
        return all;
    }
    List<String> rows(){
        List<String> rows=order();rows.removeAll(read("off"));return rows;
    }
    /** Changes are made in memory and saved together when leaving the editor. */
    final class Draft {
        final List<String> order=HomePrefs.this.order();
        final Set<String> off=read("off"),hidden=hidden(),pinned=pinned(),preferred=preferred();
        boolean family=family();
        int density=density();
        String start=startup();
        boolean reload(){return family!=family()||!hidden.equals(hidden());}
        boolean changed(){
            return reload()||!pinned.equals(pinned())||!preferred.equals(preferred())||density!=density()
                ||!start.equals(startup())||!order.equals(HomePrefs.this.order())||!off.equals(read("off"));
        }
        void save(){
            store.edit().putStringSet(prefix+"preferred",preferred).putStringSet(prefix+"pinned",pinned)
                .putStringSet(prefix+"hidden",hidden).putBoolean(prefix+"family",family)
                .putInt(prefix+"density",density).putString(prefix+"startup",start)
                .putString(prefix+"order",android.text.TextUtils.join(",",order))
                .putStringSet(prefix+"off",off).apply();
        }
    }
}

/** The menu and editor share a focus model for Android TV, Fire TV and touch screens. */
abstract class Customize extends Browse {
    abstract void applyHomeSettings(boolean reload);
    boolean customizing;
    @Override void clear(Runnable onBack){customizing=false;super.clear(onBack);}
    void customize(){new HomeEditor().show();}
    private static final int PREFER=0, GROUPS=1, ROWS=2, START=3, SIZE=4, FAMILY=5;
    private static final String[] MENU={"Languages & interests","Manage groups","Home rows","Startup screen","Card size","Family filter"};
    private static final String[] HELP={
        "Choose which languages and groups appear first on Home.",
        "Choose which groups to show. Pin your favorites to Home.",
        "Use the arrows beside a row to move it up or down.",
        "If this section becomes unavailable, Indi TV opens Home.",
        "Adjust how many titles fit on each row of the Home screen.",
        "Hide groups labeled for adults. Portal restrictions always apply."
    };
    private static final String[] ROW_NAMES={"Continue watching","Recently watched","Favorites",
        "Live now","Movies","Series","Live sports","Frequently watched","More groups"};
    private static final class Option {
        final String key,title,section;
        Option(String k,String t,String s){key=k;title=t;section=s;}
    }
    private final class HomeEditor {
        final HomePrefs.Draft draft=new HomePrefs(pref,scope).new Draft();
        final Portal source=portal;
        final List<Option> options=new ArrayList<>();
        final TextView[] menu=new TextView[MENU.length];
        final int[] positions=new int[MENU.length];
        int tab,action;
        TextView headline,help,empty,done,status;
        ListView list;
        EditText filter;
        BaseAdapter adapter;
        boolean loading=true,unavailable,fallbackHome;
        String query="";
        int actionCount(){return tab==ROWS?3:tab==GROUPS?2:1;}
        void show(){
            boolean inList=list!=null&&list.hasFocus();
            clear(()->{
                if(list.hasFocus()||filter.hasFocus())menu[tab].requestFocusFromTouch();
                else finishEditor();
            });
            customizing=true;redraw=this::show;
            layer.setBackgroundColor(INK);
            text("SETTINGS",33,17,300,19,12,MINT,true).setLetterSpacing(.12f);
            text("Customize Home",31,37,500,43,31,TEXT,true);
            button("Cancel",669,29,110,39,Customize.this::settings);
            done=button("Done",790,29,137,39,this::finishEditor);
            done.setOnFocusChangeListener((v,f)->styleDone());styleDone();
            View sheet=new View(Customize.this);sheet.setBackground(shape(PANEL,14,0));
            box(layer,sheet,315,95,612,vh()-151);
            headline=text("",336,108,570,32,22,TEXT,true);
            help=text("",336,143,570,24,15,SUB,false);
            empty=text("",336,243,570,55,16,FAINT,false);
            status=text("",32,vh()-42,894,34,14,SUB,false);
            for(int n=0;n<menu.length;n++){
                int index=n;
                TextView control=menu[n]=button(MENU[n],32,97+n*54,265,46,()->{
                    selectTab(index);intoList();
                });
                control.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
                control.setPadding(d(15),0,d(10),0);
                control.setOnFocusChangeListener((v,f)->{
                    if(f&&list!=null)selectTab(index);
                    styleMenu(index);
                });
                control.setOnKeyListener((v,k,e)->{
                    if(k!=KeyEvent.KEYCODE_DPAD_RIGHT)return false;
                    if(e.getAction()==KeyEvent.ACTION_DOWN)intoList();
                    return true;
                });
            }
            lines("Applies to this portal on this device.",37,427,251,58,14,FAINT,2,false);
            filter=input("Find a language, group or section",query,336,176,570);
            filter.setSelection(query.length());
            list=new ListView(Customize.this);
            styleList(list);list.setVerticalScrollBarEnabled(true);
            list.setDivider(new ColorDrawable(0));list.setDividerHeight(d(4));
            list.setOnFocusChangeListener((v,f)->{if(!f)action=0;styleActions();legend();});
            list.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
                public void onItemSelected(AdapterView<?> a,View v,int p,long id){positions[tab]=p;styleActions();}
                public void onNothingSelected(AdapterView<?> a){styleActions();}
            });
            list.setOnKeyListener((v,k,e)->{
                if(k!=21&&k!=22&&k!=23&&k!=66&&k!=160)return false;
                if(e.getAction()!=KeyEvent.ACTION_DOWN||e.getRepeatCount()>0)return true;
                int pos=list.getSelectedItemPosition();
                if(k==21&&action==0)menu[tab].requestFocus();
                else if(k==21||k==22){
                    action=Math.max(0,Math.min(actionCount()-1,action+(k==21?-1:1)));
                    styleActions();legend();
                }else if(pos>=0&&pos<options.size())activate(pos,action);
                return true;
            });
            adapter=new BaseAdapter(){
                public int getCount(){return options.size();}
                public Option getItem(int p){return options.get(p);}
                public long getItemId(int p){return p;}
                public View getView(int p,View recycle,ViewGroup parent){return row(p);}
            };
            list.setAdapter(adapter);
            box(layer,list,332,176,578,vh()-247);
            ime(filter,list);
            observe(filter,()->{query=filter.getText().toString();positions[tab]=0;refresh();});
            selectTab(tab);
            if(inList)intoList();else menu[tab].requestFocusFromTouch();
            if(loading){
                int mark=page;
                pool.execute(()->{
                    boolean failed=false;
                    for(String kind:new String[]{MOVIE,SERIES}){
                        if(source.closed)return;
                        try{source.categories(kind);}catch(Exception ex){failed=true;}
                    }
                    boolean incomplete=failed;
                    later(mark,()->{
                        loading=false;unavailable=incomplete;
                        if(tab==GROUPS||tab==PREFER||tab==START)refresh();
                    });
                });
            }
        }
        void styleMenu(int i){
            TextView b=menu[i];boolean focus=b.hasFocus();
            b.setBackground(shape(focus?Color.WHITE:tab==i?AQUA:0,8,0));
            b.setTextColor(focus?INK:tab==i?MINT:SUB);
        }
        void styleDone(){
            done.setBackground(shape(done.hasFocus()?Color.WHITE:MINT,7,0));done.setTextColor(INK);
        }
        void finishEditor(){
            if(!draft.changed()){settings();return;}
            boolean reload=draft.reload();draft.save();applyHomeSettings(reload);
        }
        void intoList(){
            if(!options.isEmpty())list.requestFocusFromTouch();
            else if(filter.isShown())filter.requestFocusFromTouch();
        }
        void selectTab(int next){
            boolean changed=tab!=next;
            tab=next;action=0;
            if(changed&&!query.isEmpty())filter.setText("");
            for(int i=0;i<menu.length;i++)styleMenu(i);
            headline.setText(MENU[tab]);help.setText(HELP[tab]);
            boolean showFilter=tab==GROUPS||tab==PREFER;
            filter.setVisibility(showFilter?View.VISIBLE:View.GONE);
            FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)list.getLayoutParams();
            lp.topMargin=d(showFilter?233:176);lp.height=d(vh()-71)-lp.topMargin;list.setLayoutParams(lp);
            refresh();
        }
        void legend(){
            if(!list.hasFocus()){status.setText("OK   Open       Back   Save and close");return;}
            if(tab==GROUPS||tab==ROWS){
                String what=action==0?"Show or hide":tab==GROUPS?"Pin or unpin":action==1?"Move up":"Move down";
                status.setText("OK   "+what+"       ← →   Choose action       Back   Menu");
            }else status.setText("OK   "+(tab==PREFER?"Add or remove":"Select")+"       Back   Menu");
        }
        void add(String key,String title){options.add(new Option(key,title,""));}
        void refresh(){
            options.clear();
            if(tab==PREFER||tab==GROUPS){
                Set<String> seen=new HashSet<>();
                String search=query.toLowerCase(Locale.ROOT).trim();
                for(String kind:new String[]{LIVE,MOVIE,SERIES}){
                    String section=LIVE.equals(kind)?"Live TV":MOVIE.equals(kind)?"Movies":"Series";
                    for(Map.Entry<String,String> e:source.availableGroups(kind).entrySet()){
                        String title=e.getValue(),key=Portal.groupKey(kind,e.getKey());
                        if(draft.family&&Portal.adult(title))continue;
                        String family=Grouping.family(title);
                        if(!search.isEmpty()&&!(title+" "+family+" "+section).toLowerCase(Locale.ROOT).contains(search))continue;
                        if(tab==GROUPS)options.add(new Option(key,title,section));
                        else if(!draft.hidden.contains(key)&&!family.isEmpty()&&seen.add(family))add(family,family);
                    }
                }
            }else if(tab==ROWS){
                for(String key:draft.order)add(key,ROW_NAMES[HomePrefs.DEFAULT.indexOf(key)]);
            }else if(tab==START){
                add(HOME,"Home");
                if(available(LIVE))add("last","Last channel");
                for(int i=1;i<SECTIONS.length;i++)
                    if(!"settings".equals(SECTIONS[i])&&available(SECTIONS[i]))add(SECTIONS[i],LABELS[i]);
                fallbackHome=true;
                for(Option item:options)if(item.key.equals(draft.start))fallbackHome=false;
            }else if(tab==SIZE){
                add("-1","Compact");add("0","Standard");add("1","Large");
            }else {
                add("on","On · Hide mature groups");add("off","Off · Follow portal settings");
            }
            boolean blank=options.isEmpty();
            String note=loading?"Loading groups…":unavailable?"Some groups are unavailable.":query.isEmpty()?
                "No groups available for this portal.":"No matching groups.";
            empty.setText(blank?note:"");empty.setVisibility(blank?View.VISIBLE:View.GONE);
            if((tab==PREFER||tab==GROUPS)&&!blank){
                headline.setText(MENU[tab]+"    ·    "+number(options.size()));
            }else headline.setText(MENU[tab]);
            adapter.notifyDataSetChanged();
            list.setSelection(Math.min(positions[tab],Math.max(0,options.size()-1)));
            if(blank&&list.hasFocus())menu[tab].requestFocus();
            legend();
        }
        String badge(Option item,int a){
            String key=item.key;
            if(tab==ROWS)return a==0?draft.off.contains(key)?"Hidden":"Shown":a==1?"↑":"↓";
            if(tab==GROUPS)return a==0?draft.hidden.contains(key)?"Hidden":"Shown":draft.pinned.contains(key)?"Pinned":"Pin";
            boolean selected=tab==PREFER?draft.preferred.contains(key):tab==START?key.equals(fallbackHome?HOME:draft.start):
                tab==SIZE?key.equals(""+draft.density):draft.family==key.equals("on");
            return selected?"Selected":tab==PREFER?"Add":"Select";
        }
        LinearLayout row(int pos){
            Option item=options.get(pos);
            LinearLayout row=new LinearLayout(Customize.this);
            row.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setLayoutParams(new AbsListView.LayoutParams(MATCH,d(48)));
            row.setBackground(rowBg(CARD));row.setPadding(d(12),0,d(5),0);
            if(tab==GROUPS)row.addView(label(item.section,13,FAINT,false),d(62),MATCH);
            TextView name=label(item.title,15,TEXT,true);
            name.setOnClickListener(v->activate(pos,0));
            row.addView(name,new LinearLayout.LayoutParams(0,MATCH,1));
            for(int a=0;a<actionCount();a++){
                int column=a;
                TextView chip=label(badge(item,a),a>0&&tab==ROWS?19:13,MINT,true);
                chip.setGravity(Gravity.CENTER);
                chip.setOnClickListener(v->activate(pos,column));
                if(tab==ROWS&&a>0)chip.setContentDescription(a==1?"Move up":"Move down");
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(d(a>0&&tab==ROWS?43:86),d(36));
                lp.leftMargin=d(5);row.addView(chip,lp);
            }
            decorate(row,pos);return row;
        }
        void styleActions(){
            if(list==null)return;
            for(int i=0;i<list.getChildCount();i++){
                View child=list.getChildAt(i);
                if(child instanceof LinearLayout)decorate((LinearLayout)child,list.getFirstVisiblePosition()+i);
            }
        }
        void decorate(LinearLayout row,int pos){
            int count=actionCount(),first=row.getChildCount()-count;
            if(first<1)return;
            for(int i=0;i<count;i++){
                TextView chip=(TextView)row.getChildAt(first+i);
                boolean focused=list.hasFocus()&&list.getSelectedItemPosition()==pos&&action==i;
                String label=chip.getText().toString();
                boolean on="Pinned".equals(label)||"Shown".equals(label)||"Selected".equals(label);
                chip.setTextColor(focused?INK:on?MINT:SUB);
                chip.setBackground(shape(focused?Color.WHITE:on?AQUA:0xff36363d,6,0));
            }
        }
        void toggle(Set<String> values,String key){if(!values.remove(key))values.add(key);}
        void activate(int pos,int column){
            if(pos<0||pos>=options.size())return;
            String key=options.get(pos).key;
            if(tab==PREFER)toggle(draft.preferred,key);
            else if(tab==GROUPS){
                if(column==0){
                    toggle(draft.hidden,key);
                    if(draft.hidden.contains(key))draft.pinned.remove(key);
                }else if(draft.hidden.contains(key)){say("Show this group before pinning it");return;}
                else toggle(draft.pinned,key);
            }else if(tab==ROWS){
                if(column==0){
                    if(!draft.off.contains(key)&&draft.off.size()>=draft.order.size()-1){say("Keep at least one Home row");return;}
                    toggle(draft.off,key);
                }else{
                    int next=pos+(column==1?-1:1);
                    if(next<0||next>=draft.order.size())return;
                    Collections.swap(draft.order,pos,next);pos=next;
                }
            }else if(tab==START){draft.start=key;fallbackHome=false;}
            else if(tab==SIZE)draft.density=Integer.parseInt(key);
            else draft.family="on".equals(key);
            int oldTop=list.getFirstVisiblePosition();
            View top=list.getChildAt(0);
            int offset=top==null?0:top.getTop();
            positions[tab]=pos;
            boolean touch=list.isInTouchMode();
            View selected=list.getChildAt(pos-oldTop);
            int y=selected==null?0:selected.getTop();
            boolean visible=selected!=null&&y>=0&&selected.getBottom()<=list.getHeight();
            if(tab==ROWS&&column>0)refresh();else adapter.notifyDataSetChanged();
            if(touch)list.setSelectionFromTop(oldTop,offset);
            else if(visible)list.setSelectionFromTop(pos,y);
            else list.setSelection(pos);
            list.post(this::styleActions);
        }
    }
}
