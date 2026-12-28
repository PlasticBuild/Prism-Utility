package com.plasticbuild.prism;

import org.json.JSONObject;
import org.json.JSONArray;
import java.io.IOException;
import java.net.URL;

public class UpdateTest {
    static int passed;
    static final String ASSET="Prism-Utility-0.2.0.apk";
    static void check(boolean ok) { if(!ok) throw new AssertionError("check "+passed); passed++; }
    interface Checked {void run() throws Exception;}
    static void reject(Checked r) throws Exception {
        try {r.run();} catch(IOException expected){passed++;return;}
        throw new AssertionError("Expected rejected release "+passed);
    }
    static JSONObject release(String tag,String name) throws Exception {
        return new JSONObject().put("draft",false).put("prerelease",false).put("tag_name",tag).put("assets",new JSONArray().put(
          new JSONObject().put("name",name).put("size",286717895L).put("state","uploaded").put("browser_download_url","https://github.com/PlasticBuild/Prism-Utility/releases/download/"+tag+"/"+name).put("digest","sha256:"+"0".repeat(64))));
    }
    public static void main(String[] args) throws Exception {
        JSONObject good=release("v0.2.0",ASSET);
        UpdateRelease candidate=UpdateRelease.parse(good,"0.1.0");
        check(candidate.version.equals("0.2.0"));check(candidate.size==286717895);
        check(UpdateRelease.parse(good,"0.2.0")==null);
        check(UpdateRelease.parse(good,"0.10.0")==null);
        check(UpdateRelease.parse(release("v0.10.0","Prism-Utility.apk"),"0.9.9").version.equals("0.10.0"));
        byte[] hash=new byte[32];
        candidate.verifyDownload(candidate.size,hash);passed++;
        reject(()->candidate.verifyDownload(candidate.size-1,hash));
        hash[1]=1;reject(()->candidate.verifyDownload(candidate.size,hash));
        for(String flag:new String[]{"draft","prerelease"})
            reject(()->UpdateRelease.parse(release("v0.2.0",ASSET).put(flag,true),"0.1.0"));
        for(String tag:new String[]{"v1.1","v2.0.0-beta","../v0.3.0","v9999999.0.0"})
            reject(()->UpdateRelease.parse(release(tag,ASSET),"0.1.0"));
        for(String key:new String[]{"name","size","digest","state","browser_download_url"}) {
            JSONObject bad=release("v0.2.0",ASSET);
            bad.getJSONArray("assets").getJSONObject(0).put(key,key.equals("size")?2L*1024*1024*1024:"invalid");
            reject(()->UpdateRelease.parse(bad,"0.1.0"));
        }
        JSONObject missing=release("v0.2.0",ASSET);
        missing.getJSONArray("assets").getJSONObject(0).remove("digest");
        reject(()->UpdateRelease.parse(missing,"0.1.0"));
        for(String url:new String[]{"https://release-assets.githubusercontent.com/file","https://objects.githubusercontent.com/file"})
            check(UpdateRelease.trustedRedirect(new URL(url)));
        for(String url:new String[]{"http://objects.githubusercontent.com/file","https://objects.githubusercontent.com.invalid/file","https://objects.githubusercontent.com:4443/file","https://objects.githubusercontent.com@invalid.example/file"})
            check(!UpdateRelease.trustedRedirect(new URL(url)));
        System.out.println("Updater checks passed: "+passed);
    }
}
