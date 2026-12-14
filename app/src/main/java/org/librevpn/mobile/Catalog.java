package org.librevpn.mobile;

import java.util.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.*;
import javax.net.ssl.HttpsURLConnection;

final class Catalog {
    static final String URL_STRING="https://www.vpngate.net/api/iphone/";
    static final class Relay {
        final String ip, country, config; final long score, speed;
        Relay(String ip,String country,String config,long score,long speed){this.ip=ip;this.country=country;this.config=config;this.score=score;this.speed=speed;}
        public String toString(){return country+" · "+ip+" · "+(speed/1000000)+" Mb/s";}
    }
    static byte[] readBounded(InputStream in,int max) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream(); byte[] b=new byte[8192]; int n;
        while((n=in.read(b))!=-1){if(out.size()+n>max)throw new IOException("Fichier trop volumineux");out.write(b,0,n);}return out.toByteArray();
    }
    static final long CACHE_MAX_AGE=72L*3600*1000;
    static List<Relay> readCache(File file,long now) throws IOException {
        long age=now-file.lastModified();if(!file.isFile()||age<0||age>CACHE_MAX_AGE)throw new IOException("Catalogue local expiré");
        try(InputStream in=new FileInputStream(file)){return parse(new String(readBounded(in,25_000_000),StandardCharsets.UTF_8));}
    }
    static List<Relay> fetch(File cache) throws IOException {
        HttpsURLConnection c=(HttpsURLConnection)new URL(URL_STRING).openConnection();
        c.setConnectTimeout(15000);c.setReadTimeout(20000);c.setInstanceFollowRedirects(false);c.setRequestProperty("User-Agent","LibreVPN Android/1.2");
        try {if(c.getResponseCode()!=200)throw new IOException("HTTP "+c.getResponseCode());try(InputStream in=c.getInputStream()){byte[] raw=readBounded(in,25_000_000);List<Relay> result=parse(new String(raw,StandardCharsets.UTF_8));
            File tmp=null;try{tmp=File.createTempFile("catalog-",".tmp",cache.getParentFile());try(OutputStream out=new FileOutputStream(tmp)){out.write(raw);}if(!tmp.renameTo(cache))throw new IOException("Cache non enregistré");}catch(IOException ignored){}finally{if(tmp!=null)tmp.delete();}return result;}} finally{c.disconnect();}
    }
    static List<String> csv(String s){List<String> r=new ArrayList<>();StringBuilder b=new StringBuilder();boolean quoted=false;for(int i=0;i<s.length();i++){char ch=s.charAt(i);if(ch=='"'){if(quoted&&i+1<s.length()&&s.charAt(i+1)=='"'){b.append('"');i++;}else quoted=!quoted;}else if(ch==','&&!quoted){r.add(b.toString());b.setLength(0);}else b.append(ch);}if(quoted)throw new IllegalArgumentException("CSV");r.add(b.toString());return r;}
    static long number(String v){try{return Math.max(0,Long.parseLong(v));}catch(Exception e){return 0;}}
    static boolean publicIp(String ip){if(!ip.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}"))return false;int[] a=Arrays.stream(ip.split("\\.")).mapToInt(Integer::parseInt).toArray();for(int n:a)if(n>255)return false;int x=a[0],y=a[1],z=a[2];return !(x==0||x==10||x==127||x>=224||x==169&&y==254||x==172&&y>=16&&y<=31||x==192&&(y==168||y==0||y==88&&z==99)||x==100&&y>=64&&y<=127||x==198&&(y==18||y==19||y==51&&z==100)||x==203&&y==0&&z==113);}
    static List<Relay> parse(String text) throws IOException {
        List<Relay> out=new ArrayList<>(); List<String> head=null;Set<String> seen=new HashSet<>();
        for(String line:text.split("\\r?\\n")){if(line.startsWith("#HostName,")){head=csv(line.substring(1));continue;}if(head==null||line.startsWith("*")||line.isEmpty())continue;
            try{List<String> row=csv(line);String ip=row.get(head.indexOf("IP"));String code=row.get(head.indexOf("CountryShort"));if(!publicIp(ip)||!code.matches("[A-Z]{2}"))continue;
                String raw=new String(Base64.getDecoder().decode(row.get(head.indexOf("OpenVPN_ConfigData_Base64"))),StandardCharsets.UTF_8);
                String cfg=profile(raw,ip);if(!seen.add(ip))continue;String country=new Locale("",code).getDisplayCountry(Locale.FRENCH);out.add(new Relay(ip,country,cfg,number(row.get(head.indexOf("Score"))),number(row.get(head.indexOf("Speed")))));
            }catch(RuntimeException ignored){}
        }
        out.sort(Comparator.comparingLong((Relay r)->r.score).reversed());if(out.isEmpty())throw new IOException("Aucun relais compatible trouvé");return out;
    }
    // Preserve catalog ranking, avoid retrying the same relay, and cap attempts.
    static List<Relay> alternatives(List<Relay> list,int selected,int limit){
        List<Relay> out=new ArrayList<>();Set<String> seen=new HashSet<>();
        if(selected>=0&&selected<list.size())seen.add(list.get(selected).ip);
        for(Relay r:list){if(out.size()>=limit)break;if(seen.add(r.ip))out.add(r);}return out;
    }
    static String profile(String raw,String forcedIp){
        if(raw.length()>200000||raw.indexOf(0)>=0)throw new IllegalArgumentException("Profil invalide");
        Map<String,String> values=new HashMap<>(),blocks=new LinkedHashMap<>();String active=null;StringBuilder content=new StringBuilder();String[] remote=null;boolean authUser=false;
        for(String orig:raw.replace("\uFEFF","").split("\\r?\\n")){String s=orig.trim();if(active!=null){if(s.equals("</"+active+">")){if(blocks.containsKey(active))throw new IllegalArgumentException("Bloc dupliqué");blocks.put(active,pem(active,content.toString()));active=null;}else content.append(s).append('\n');continue;}
            if(s.isEmpty()||s.startsWith("#")||s.startsWith(";"))continue;
            if(s.matches("<(ca|cert|key|tls-auth|tls-crypt)>")){active=s.substring(1,s.length()-1);content.setLength(0);continue;}
            if(s.startsWith("<"))throw new IllegalArgumentException("Bloc inconnu");String[] a=s.split("\\s+");if(a[0].equals("remote")&&remote==null)remote=a;if(a[0].equals("auth-user-pass"))authUser=true;if(a.length==2)values.putIfAbsent(a[0],a[1]);
        }
        if(active!=null||!blocks.containsKey("ca")||remote==null||remote.length<3||remote.length>4||blocks.containsKey("cert")!=blocks.containsKey("key"))throw new IllegalArgumentException("Profil incomplet");
        String host=forcedIp==null?remote[1]:forcedIp;if(!host.matches("[a-zA-Z0-9][a-zA-Z0-9.-]{0,252}"))throw new IllegalArgumentException("Hôte invalide");int port=Integer.parseInt(remote[2]);String proto=remote.length==4?remote[3]:values.getOrDefault("proto","udp");if(proto.equals("tcp"))proto="tcp-client";if(!Arrays.asList("udp","udp4","tcp-client","tcp4-client").contains(proto)||port<1||port>65535)throw new IllegalArgumentException("Protocole invalide");
        String cipher=values.getOrDefault("cipher","AES-128-CBC"),auth=values.getOrDefault("auth","SHA1");if(!Arrays.asList("AES-128-CBC","AES-192-CBC","AES-256-CBC","AES-128-GCM","AES-256-GCM").contains(cipher)||!Arrays.asList("SHA1","SHA256","SHA384","SHA512").contains(auth))throw new IllegalArgumentException("Chiffrement incompatible");
        StringBuilder b=new StringBuilder("client\ndev tun\nnobind\npersist-key\npersist-tun\nremote-cert-tls server\ntls-version-min 1.2\nredirect-gateway def1\nallow-compression no\nverb 3\n");b.append("remote ").append(host).append(' ').append(port).append("\nproto ").append(proto).append("\ncipher ").append(cipher).append("\nauth ").append(auth).append("\ndata-ciphers AES-256-GCM:AES-128-GCM").append(cipher.endsWith("CBC")?":"+cipher:"").append("\ndata-ciphers-fallback ").append(cipher).append('\n');
        if(authUser)b.append("auth-user-pass\n");String dir=values.get("key-direction");if(blocks.containsKey("tls-auth")&&("0".equals(dir)||"1".equals(dir)))b.append("key-direction ").append(dir).append('\n');for(Map.Entry<String,String> e:blocks.entrySet())b.append('<').append(e.getKey()).append(">\n").append(e.getValue()).append("</").append(e.getKey()).append(">\n");return b.toString();
    }
    static String pem(String type,String input){String kind=null;int count=0,body=0;StringBuilder out=new StringBuilder();for(String s:input.split("\n")){if(s.isEmpty()||s.startsWith("#"))continue;if(kind==null){Matcher m=Pattern.compile("-----BEGIN (.+)-----").matcher(s);if(!m.matches())throw new IllegalArgumentException("PEM invalide");kind=m.group(1);boolean ok=type.equals("ca")||type.equals("cert")?kind.equals("CERTIFICATE"):type.equals("key")?Arrays.asList("PRIVATE KEY","RSA PRIVATE KEY","EC PRIVATE KEY").contains(kind):kind.equals("OpenVPN Static key V1");if(!ok)throw new IllegalArgumentException("PEM interdit");body=0;}else if(s.equals("-----END "+kind+"-----")){if(body==0)throw new IllegalArgumentException("PEM vide");kind=null;count++;}else{if(!s.matches("[A-Za-z0-9+/=]+"))throw new IllegalArgumentException("PEM invalide");body++;}out.append(s).append('\n');}if(kind!=null||count==0)throw new IllegalArgumentException("PEM incomplet");return out.toString();}
}
