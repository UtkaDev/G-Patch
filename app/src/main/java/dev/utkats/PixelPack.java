package dev.utkats;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** Import only known audio bytes. Neither archive paths nor scripts reach root. */
final class PixelPack {
    static void extract(InputStream source, InputStream catalog, File output) throws IOException {
        Map<String,String> wanted = new HashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(catalog, StandardCharsets.UTF_8))) {
            for (String line; (line=r.readLine())!=null;) wanted.put(line.substring(65), line.substring(0,64));
        }
        if (wanted.size()!=93 || !output.mkdir()) throw new IOException("Cannot stage audio");
        try (ZipInputStream zip = new ZipInputStream(source)) {
            int entries=0, total=0;
            byte[] buf = new byte[16384];
            for (ZipEntry e; (e=zip.getNextEntry())!=null;) {
                if (++entries>1500) throw new IOException("Too many entries");
                String path=e.getName();
                if(path.startsWith("/") || path.contains("../") || path.indexOf(92)>=0)
                    throw new IOException("Invalid entry");
                int slash=path.lastIndexOf('/',path.lastIndexOf('/')-1);
                String key=path.substring(slash+1);
                String hash=wanted.remove(key);
                ByteArrayOutputStream data=new ByteArrayOutputStream();
                for(int n;(n=zip.read(buf))!=-1;) {
                    total+=n;
                    if(total>64*1024*1024 || data.size()+n>2097152) throw new IOException("Archive limit");
                    if(hash!=null)data.write(buf,0,n);
                }
                if(hash==null) continue;
                byte[] audio=data.toByteArray();
                if(!hash.equals(digest(audio))) throw new IOException("Unexpected audio " + key);
                File f=new File(output,key);
                Files.createDirectories(f.getParentFile().toPath());
                if(!key.startsWith("ui/")) fixTitle(audio,f.getName());
                Files.write(f.toPath(),audio);
            }
        }
        if(!wanted.isEmpty()) throw new IOException("Missing " + wanted.size() + " sounds");
    }

    private static String digest(byte[] bytes) {
        try {
            byte[] sha=MessageDigest.getInstance("SHA-256").digest(bytes);
            return String.format(Locale.ROOT,"%064x",new java.math.BigInteger(1,sha));
        } catch(NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    // Replace the Pixel resource URI in the Vorbis comment. A padding comment
    // preserves page lengths and audio packets. Ogg uses a non-reflected CRC.
    private static void fixTitle(byte[] data,String name) throws IOException {
        String stem=name.substring(0,name.length()-4);
        StringJoiner title=new StringJoiner(" ");
        for(String word:stem.split("_")) title.add(Character.toUpperCase(word.charAt(0))+word.substring(1));
        String label=switch(stem) {
            case "Schools_out" -> "School's Out";
            case "Orders_up" -> "Order's Up";
            default -> title.toString();
        };
        ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int page=pageEnd(data,0), end=pageEnd(data,page);
        int vendor=page+27+(data[page+26]&255)+7;
        int count=vendor+4+b.getInt(vendor);
        int pos=count+4;
        for(int i=0;i<b.getInt(count);i++) {
            int len=b.getInt(pos);
            if(new String(data,pos+4,len,StandardCharsets.UTF_8).startsWith("TITLE=")) {
                byte[] tag=("TITLE="+label).getBytes(StandardCharsets.UTF_8);
                int spare=len-tag.length-4;
                if(spare<4 || pos+4+len>end) throw new IOException("Bad metadata");
                b.putInt(count,b.getInt(count)+1);
                b.position(pos);
                b.putInt(tag.length).put(tag).putInt(spare).putInt(0x3d444150);
                Arrays.fill(data,b.position(),pos+4+len,(byte)32);
                b.putInt(page+22,0);
                int crc=0;
                for(int n=page;n<end;n++) {
                    crc^=data[n]<<24;
                    for(int bit=0;bit<8;bit++) crc=(crc<<1)^(crc<0 ? 0x04c11db7 : 0);
                }
                b.putInt(page+22,crc);
                return;
            }
            pos+=4+len;
        }
        throw new IOException("Missing title");
    }

    private static int pageEnd(byte[] data,int start) {
        int count=data[start+26]&255, end=start+27+count;
        for(int i=0;i<count;i++)end+=data[start+27+i]&255;
        return end;
    }
}
