package org.librevpn.mobile;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.io.*;
public class CatalogTest {
    static int n=0;
    static void check(boolean ok){if(!ok)throw new AssertionError("test "+(n+1));n++;}
    static void rejects(Runnable r){boolean refused=false;try{r.run();}catch(IllegalArgumentException e){refused=true;}check(refused);}
    public static void main(String[] args)throws Exception{
        String p="client\nremote example.org 1194\nproto udp\n<ca>\n-----BEGIN CERTIFICATE-----\nQUJD\n-----END CERTIFICATE-----\n</ca>\n";
        String safe=Catalog.profile(p+"up /tmp/evil\nscript-security 3\n", "8.8.8.8");
        check(safe.contains("remote 8.8.8.8 1194"));check(!safe.contains("/tmp/evil")&&!safe.contains("script-security"));check(safe.contains("remote-cert-tls server")&&safe.contains("allow-compression no"));
        rejects(()->Catalog.profile(p.replace("1194","99999"),null));rejects(()->Catalog.profile(p.replace("QUJD","</ca>\n<foo>"),null));rejects(()->Catalog.profile(p.replace("proto udp","proto invalid"),null));
        check(!Catalog.publicIp("192.168.1.2")&&!Catalog.publicIp("127.0.0.1")&&Catalog.publicIp("8.8.8.8"));
        String b=Base64.getEncoder().encodeToString(p.getBytes(StandardCharsets.UTF_8));
        String csv="#HostName,IP,Score,Speed,CountryShort,OpenVPN_ConfigData_Base64\nfoo,8.8.8.8,9,1000000,US,"+b+"\nbar,9.9.9.9,100,2000000,JP,"+b+"\nprivate,10.0.0.1,1000,1,US,"+b+"\n*\n";
        var list=Catalog.parse(csv);check(list.size()==2&&list.get(0).ip.equals("9.9.9.9"));
        check(Catalog.csv("a,\"b,c\",d").get(1).equals("b,c"));
        boolean tooBig=false;try{Catalog.readBounded(new ByteArrayInputStream(new byte[4]),3);}catch(IOException e){tooBig=true;}check(tooBig);
        File cache=File.createTempFile("librevpn-test",".csv");try{try(OutputStream out=new FileOutputStream(cache)){out.write(csv.getBytes(StandardCharsets.UTF_8));}check(Catalog.readCache(cache,System.currentTimeMillis()).size()==2);boolean expired=false;try{Catalog.readCache(cache,cache.lastModified()+Catalog.CACHE_MAX_AGE+1);}catch(IOException e){expired=true;}check(expired);}finally{cache.delete();}
        check(Catalog.alternatives(list,0,5).size()==1&&Catalog.alternatives(list,0,5).get(0).ip.equals("8.8.8.8"));
        check(Catalog.alternatives(list,1,1).get(0).ip.equals("9.9.9.9"));
        check(Catalog.alternatives(list,0,0).isEmpty());
        check(Catalog.alternatives(java.util.Arrays.asList(list.get(0),list.get(0),list.get(1)),0,5).size()==1);
        System.out.println(n+" tests de logique réussis.");
    }
}
