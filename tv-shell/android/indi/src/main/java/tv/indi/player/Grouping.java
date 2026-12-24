package tv.indi.player;

import java.util.*;

/** A shortcut never replaces the provider label or its type + category ID. */
final class Grouping {
    private static final Map<String,String> labels=new HashMap<>();
    private static final Set<String> sports=new HashSet<>(Arrays.asList(
        "SPORT","SPORTS","CRICKET","FOOTBALL","SOCCER","TENNIS","BASKETBALL",
        "BASEBALL","HOCKEY","MOTORSPORT","RUGBY","GOLF","KABADDI","NBA","NFL","NHL","MLB","F1"));
    static {
        for(String s:("Hindi Gujarati English Punjabi Tamil Telugu Kannada Malayalam Marathi Bengali "+
            "Odia Bhojpuri Urdu Assamese Nepali Sinhala Sanskrit Sindhi Haryanvi Rajasthani Bangla "+
            "Arabic French Spanish Portuguese German Italian Turkish Korean Japanese Mandarin Chinese "+
            "Cantonese Swedish Dutch Russian Persian Polish Filipino Thai Vietnamese Indonesian Pashto "+
            "Romanian Greek Albanian Kurdish Somali Swahili").split(" "))labels.put(s.toUpperCase(Locale.ROOT),s);
        labels.put("GUJRATI","Gujarati");labels.put("PANJABI","Punjabi");
        labels.put("हिंदी","Hindi");labels.put("हिन्दी","Hindi");labels.put("ગુજરાતી","Gujarati");
        labels.put("ਪੰਜਾਬੀ","Punjabi");labels.put("தமிழ்","Tamil");labels.put("తెలుగు","Telugu");
    }
    static String family(String title){
        if(title==null||title.trim().isEmpty())return "";
        String[] tokens=title.toUpperCase(Locale.ROOT).split("[^\\p{L}\\p{M}0-9]+");
        for(String token:tokens){
            String name=labels.get(token);
            if(name!=null)return name;
            if(sports.contains(token))return "Sports";
        }
        return title.trim();
    }
    static final java.util.regex.Pattern WORDS=java.util.regex.Pattern.compile("[^A-Z0-9]+");
    static boolean sports(String title){
        if(title==null)return false;
        for(String token:WORDS.split(title.toUpperCase(Locale.ROOT)))if(sports.contains(token))return true;
        return false;
    }
    static List<String> promote(Collection<String> shown,Set<String> preferred){
        List<String> out=new ArrayList<>();
        for(String s:shown)if(preferred.contains(s))out.add(s);
        for(String s:shown)if(!preferred.contains(s))out.add(s);
        return out;
    }
    static boolean shows(String name){
        String s=name.toUpperCase(Locale.ROOT);
        return s.contains("SERIES")||s.contains("TV SHOW")||s.contains("SERIALS");
    }
}
