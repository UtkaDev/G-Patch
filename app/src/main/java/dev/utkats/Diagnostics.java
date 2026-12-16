package dev.utkats;

import android.content.Context;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.TimeUnit;

final class Diagnostics {
    private static final String FILTER = "-b main -b system -v threadtime -s UtkaTS:D UtkaPhoneAudio:D";
    static final int FILE_COUNT = 4;

    static boolean optedIn(Context context) {
        return context.createDeviceProtectedStorageContext().getSharedPreferences("diagnostics",0)
                .getBoolean("opt_in",false);
    }

    static void setOptIn(Context context,boolean on) {
        context.createDeviceProtectedStorageContext().getSharedPreferences("diagnostics",0)
                .edit().putBoolean("opt_in",on).apply();
        if(on) DiagnosticsService.ensureRunning(context);
        else {
            stop();
            context.stopService(new android.content.Intent(context,DiagnosticsService.class));
            new File(dataDirectory(context),"collect.lock").delete();
        }
    }

    static boolean previouslyAuthorized(Context context) {
        return context.createDeviceProtectedStorageContext().getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
                .getBoolean("root_verified", false);
    }

    static boolean hasPreviousCapture(Context context) {
        return new File(dataDirectory(context), "collect.lock").isFile();
    }

    static boolean checkRoot(Context context) {
        boolean granted = root("test \"$(id -u)\" = 0", null, 20);
        context.createDeviceProtectedStorageContext().getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
                .edit().putBoolean("root_verified", granted).apply();
        return granted;
    }

    private static volatile Process collector;

    static synchronized void stop() {
        Process active=collector;
        collector=null;
        if(active!=null)active.destroy();
    }

    static synchronized boolean start(Context context) {
        if(!optedIn(context))return false;
        if(collector!=null && collector.isAlive())return true;
        File directory=dataDirectory(context);
        if(!directory.isDirectory()&&!directory.mkdirs())return false;
        try {
            Process p=new ProcessBuilder("su","-c","exec /system/bin/logcat -T 1 "+FILTER)
                    .redirectError(new File("/dev/null")).start();
            collector=p;
            var app=context.getApplicationContext();
            new Thread(()->{
                try(var lines=new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))){
                    File current=new File(directory,"utka.log");
                    String line;
                    while((line=lines.readLine())!=null && collector==p && optedIn(app)){
                        if(current.length()>=262144){
                            for(int i=FILE_COUNT-1;i>0;i--){
                                var prev=i==1?current:new File(directory,"utka.log."+(i-1));
                                if(prev.isFile())Files.move(prev.toPath(),new File(directory,"utka.log."+i).toPath(),
                                        StandardCopyOption.REPLACE_EXISTING);
                            }
                        }
                        try(var writer=new java.io.FileWriter(current,true)){
                            writer.write(line);
                            writer.write(10);
                        }
                    }
                }catch(IOException ignored){}finally{p.destroy();}
            },"PatchDiagnostics").start();
            return true;
        }catch(IOException | SecurityException e){return false;}
    }

    static File exports(Context context) {
        return new File(context.getFilesDir(), "log-exports");
    }

    static String fileName(int index) {
        return index == 0 ? "utka-latest.log" : "utka-previous-" + index + ".log";
    }

    static File snapshot(Context context, boolean history) throws IOException {
        File directory = exports(context);
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Log export directory unavailable");
        File source = dataDirectory(context);
        for (int index = 0; index < (history ? FILE_COUNT : 1); index++) {
            File output = new File(directory, fileName(index));
            File staging = File.createTempFile("capture-", ".tmp", directory);
            try {
                File input = new File(source, index == 0 ? "utka.log" : "utka.log." + index);
                boolean copied = root("cat " + quote(input.getAbsolutePath()), staging, 5);
                if ((!copied || staging.length() == 0) && index == 0) {
                    copied = root("/system/bin/logcat -d -t 300 " + FILTER, staging, 5);
                }
                if (copied) Files.move(staging.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING);
                else if (index == 0) throw new IOException("Diagnostic log unavailable");
            } finally {
                Files.deleteIfExists(staging.toPath());
            }
        }
        return new File(directory, fileName(0));
    }

    private static File dataDirectory(Context context) {
        return new File(context.createDeviceProtectedStorageContext().getFilesDir(), "utka-diagnostics");
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }

    private static boolean root(String command, File output, int timeout) {
        Process process = null;
        try {
            File discard = new File("/dev/null");
            var builder = new ProcessBuilder("su", "-c", command)
                    .redirectError(discard)
                    .redirectOutput(output == null ? discard : output);
            process = builder.start();
            process.getOutputStream().close();
            return process.waitFor(timeout, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (IOException | RuntimeException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }
}
