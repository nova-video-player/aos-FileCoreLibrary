// Copyright 2017 Archos SA
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.archos.filecorelibrary;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.BaseColumns;
import android.provider.MediaStore;
import android.provider.Settings;

import androidx.core.content.ContextCompat;

import com.archos.filecorelibrary.contentstorage.DocumentUriBuilder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.channels.FileChannel;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class FileUtils {

    private static final Logger log = LoggerFactory.getLogger(FileUtils.class);

    final static char SEP = '/';
    final static String SEPARATOR = "/";
    private static final String CURRENT_DIRECTORY = ".";
    private static final String PARENT_DIRECTORY = "..";
    private static final Pattern INVALID_PERCENT_ENCODING = Pattern.compile("%(?![0-9A-Fa-f]{2})");

    public static String getParentUrl(String url) {
        int index;

        if (url.endsWith(SEPARATOR)) {
            index = url.lastIndexOf(SEPARATOR, url.length()-2);
        }
        else {
            index = url.lastIndexOf(SEPARATOR);
        }

        if (index<=0) {
            return null;
        }
        return url.substring(0, index + 1);
    }

    public static boolean isDotDirectoryEntry(String filename) {
        return CURRENT_DIRECTORY.equals(filename) || PARENT_DIRECTORY.equals(filename);
    }

    public static Boolean isNovaOwnedFile(File file) {
        if (file == null) return false;
        return file.getPath().startsWith(FileUtilsQ.publicAppDirectory) || file.getPath().startsWith(FileUtilsQ.privateAppDirectory);
    }

    public static Uri prefixPublicNfoPosterUri(Uri uri) {
        // keep the full path of remote storage and prefix it with publicAppDirectory + "/nfoPoster/"
        // full path is kept to cope with extSdCard or USB storage for which we cannot detect the root path easily
        // BUT ONLY IF it has not been granted MANAGE_EXTERNAL_STORAGE yet
        if (uri == null) return null;
        if (! canManageExternalStorage()) {
            String path = encodeUri(uri).getPath();
            if (!path.startsWith(FileUtilsQ.publicAppDirectory)) {
                String scheme = uri.getScheme();
                if (scheme != null && !scheme.equals(""))
                    scheme = scheme + "://";
                else scheme = "";
                path = path.replaceFirst("/", FileUtilsQ.publicAppDirectory + "/nfoPoster/");
                if (log.isDebugEnabled()) log.debug("prefixPublicNfoPosterUri: {} --> {}", uri, path);
                return Uri.parse(scheme + path);
            } else return uri;
        } else return uri;
    }

    public static Uri relocateNfoAppPublicDirForNfoJpgFiles(Uri uri) {
        // converts local file uri for jpg and nfo ONLY to public application uri to avoid Android Q storage restrictions
        // and creates the relocate directory if not existing
        // BUT ONLY IF it has not been granted MANAGE_EXTERNAL_STORAGE yet
        if (uri == null) return null;
        String lowerCasePath = uri.getPath();
        if (lowerCasePath == null) {
            log.error("relocateNfoAppPublicDirForNfoJpgFiles: uri path is null for {}", uri);
            return uri;
        }
        lowerCasePath = lowerCasePath.toLowerCase();
        if (lowerCasePath.endsWith(".nfo") || lowerCasePath.endsWith(".jpg")) return relocateNfoAppPublicDir(uri);
        else return uri;
    }

    public static Uri relocateNfoAppPublicDir(Uri uri) {
        // converts local file uri for a directory if localstorage only to public application uri to avoid Android Q storage restrictions
        // and creates the relocate directory if not existing
        // BUT ONLY IF it has not been granted MANAGE_EXTERNAL_STORAGE yet
        if (uri == null) return null;
        Uri relocatedUri = uri;
        if (! canManageExternalStorage()) {
            String lowerCasePath;
            String relocatedPath = uri.getPath();
            // always relocate jpg/nfo in private app dir due to SAF/Q which might cause a migration issue
            if (("file".equals(uri.getScheme()) || relocatedUri.toString().startsWith("/"))) {
                if (log.isTraceEnabled()) log.trace("relocateNfoAppPublicDir: relocatedPath {}, {}/nfoPoster", relocatedPath, FileUtilsQ.publicAppDirectory);
                if (!uri.getPath().startsWith(FileUtilsQ.publicAppDirectory + "/nfoPoster")) // avoid double prefixing
                    relocatedUri = prefixPublicNfoPosterUri(relocatedUri);
                Uri relocatedDir = removeLastSegment(relocatedUri);
                File dir = new File(relocatedDir.getPath());
                try {
                    dir.mkdirs();
                } catch (Exception e) {
                    log.error("relocateNfoAppPublicDir: cannot recreate tree structure for {}", dir.getPath());
                }
            }
            if (log.isDebugEnabled()) log.debug("relocateNfoAppPublicDir: {} -> {} = {}", uri, relocatedUri, relocatedUri.getPath());
        }
        return relocatedUri;
    }

    public static Uri getParentUrl(Uri uri) {
        if("content".equals(uri.getScheme())){
            return Uri.parse(DocumentUriBuilder.getParentUriStringAndFileName(uri).first);
        }
        return removeLastSegment(uri);
    }

    public static String removeFileSlashSlash(String url) {  // remove "file://"
        if(url.startsWith("file://"))
            return url.substring("file://".length());
        else return url;
    }

    public static Uri removeLastSegment(Uri uri){
        if (uri == null) return null;
        String str = uri.toString();
        if (log.isTraceEnabled()) log.trace("removeLastSegment input: {}", str);
        int minSlashIndex = 0;
        int schemeEnd = str.indexOf("://");
        if (schemeEnd >= 0) {
            int authorityStart = schemeEnd + 3;
            int firstSlashAfterAuthority = str.indexOf(SEPARATOR, authorityStart);
            if (firstSlashAfterAuthority < 0) {
                return null;
            }
            minSlashIndex = firstSlashAfterAuthority;
        }
        int index;
        if (str.endsWith(SEPARATOR))
            index = str.lastIndexOf(SEPARATOR, str.length()-2);
        else index = str.lastIndexOf(SEPARATOR);
        if (index < minSlashIndex || index <= 0) return null;
        if (log.isTraceEnabled()) log.trace("removeLastSegment output: {}", str.substring(0, index + 1));
        // MUST keep the trailing "/" for samba
        return Uri.parse(str.substring(0, index + 1));
    }

    /**
     * Computes the BUCKET_ID (See {@link android.provider.MediaStore.Video.VideoColumns#BUCKET_ID})
     * for this file. The id is used in our and Android's database to identify the
     * folder of a file/directory. All files / subdirectories in a directory have
     * the same id. The folder in which all these files reside has the bucket id
     * of it's parent folder. <p>
     * Note: Since the bucket id is a hash over the lowercased parent path, chances
     * are that it's not 100% perfect. Hash collision and case sensitive filenames
     * can in theory lead to some confusion.
     *
     * @return the bucket id or -1 if not available
     */
    public static int getBucketId(Uri uri) {
        // Here we do use language independent toLowerCase
        String path = uri.getPath();
        return path != null ? path.toLowerCase(Locale.ROOT).hashCode() : -1;
    }

    public static boolean isLocal(Uri uri){
        if (uri == null) return false;
        return uri.getScheme()==null||"file".equals(uri.getScheme())||"content".equalsIgnoreCase(uri.getScheme())||uri.toString().startsWith("/");
    }

    public static String getFileNameWithoutExtension(Uri uri){
        String name = getName(uri);
        return stripExtensionFromName(name);
    }

    /** Keep in sync with AVOS subtitle_get_files. A shared prefix alone can be another episode. */
    public static boolean matchesSubtitleStem(String name, String stem) {
        if (stem == null || stem.isEmpty() || name == null || !name.startsWith(stem)) return false;
        int end = stem.length();
        if (name.length() <= end || name.lastIndexOf('.') < end) return false;
        char separator = name.charAt(end);
        if (separator == '.' || separator == '[' || separator == '(') return true;
        if (separator != ' ' && separator != '-' && separator != '_') return false;
        // Allow "Film English" and "Film - English", but not "Film 2".
        int label = end + 1;
        while (label < name.length() && name.charAt(label) == ' ') label++;
        return label < name.length() && !Character.isDigit(name.charAt(label));
    }

    public static String stripExtensionFromName(String name){
        if (name != null) {
            int dotPos = name.lastIndexOf('.');
            if (dotPos > 0) {
                name = name.substring(0, dotPos);
            }
        }
        return name;
    }

    public static String getExtension(String filename) {
        if (filename == null)
            return null;
        int dotPos = filename.lastIndexOf('.');
        if (dotPos >= 0 && dotPos < filename.length()) {
            return filename.substring(dotPos + 1).toLowerCase();
        }
        return null;
    }

    //useful for uris in content://
    public static Uri getRealUriFromVideoURI(Context context, Uri contentUri) {
        // Issues this function addresses:
        // - We would like to use content:// URIs everywhere, because that's the modern thing to do
        //     We might not have access to simple files even /sdcard/xxxx.mkv because of storage restrictions
        // - However, not all devices provide content:// access on all files
        // For instance, on some Huawei devices running Lollipop, the media store contains
        //   samples in /system. But Huawei's MediaProvider doesn't allow access to /system through
        //   their DocumentProvider. So we must resort to good old file:/// access
        // To handle this, we try to access to file:/// URI, and we use this one if we can read it.
        // Otherwise we use original content:// uri

        if(!contentUri.getScheme().equals("content"))
            return contentUri;

        // log contentUri.getHost() to whitelist only MediaProvider for this file:/// access
        if (log.isDebugEnabled()) log.debug("getRealUriFromVideoURI: contentUri.getHost()={}", contentUri.getHost());
        Cursor cursor = null;

        String[] proj = { MediaStore.Video.Media.DATA };
        try {
            cursor = context.getContentResolver().query(contentUri,  proj, null, null, null);
            if(cursor==null)
                return contentUri;
            int column_index = cursor.getColumnIndex(MediaStore.Video.Media.DATA);
            cursor.moveToFirst();
            if(cursor.getCount()==0
                    ||column_index<0||cursor.getString(column_index)==null) {
                return contentUri;
            }
            String uri = cursor.getString(column_index);
            Uri parsed = Uri.parse(uri);
            if (parsed.getPath() != null)
                if(!(new File(parsed.getPath()).canRead())) // if not openable do not try
                    return contentUri;
            return parsed;
        } catch (SecurityException | IllegalArgumentException e) {
            // The authority may belong to a third-party app whose ContentProvider is not exported
            // (e.g. a bundled TV file manager) or otherwise denies cross-process access, so the
            // query throws instead of resolving. This lookup is best-effort: keep the original
            // content:// URI rather than letting the exception escape into the caller (and, from
            // the PLAYER_SERVICE_STARTED broadcast receiver, crash the whole app).
            log.warn("getRealUriFromVideoURI: cannot resolve authority={} ({}); keeping content uri",
                    contentUri.getAuthority(), e.getClass().getSimpleName());
            return contentUri;
        } finally {
            if (cursor != null)
                cursor.close();
        }
    }

    public static Uri getContentUriFromFileURI(Context context, Uri dataUri) {
        if(!"file".equals(dataUri.getScheme()))
            return null;
        dataUri = Uri.parse(dataUri.getPath());
        Cursor cursor = null;
        try {

            String where= MediaStore.MediaColumns.DATA +"= ?";
            String[] whereArg = { dataUri.toString() };
            String[] proj = { BaseColumns._ID};
            cursor = context.getContentResolver().query(MediaStore.Files.getContentUri("external"),  proj, where, whereArg, null);
            if(cursor==null) {
                return null;
            }
            int column_index = cursor.getColumnIndex( BaseColumns._ID);
            cursor.moveToFirst();
            if(cursor.getCount()==0
                    ||column_index<0||cursor.getInt(column_index)==-1) {
                cursor.close();
                return null;
            }
            String uri = MediaStore.Files.getContentUri("external").toString()+"/"+cursor.getInt(column_index);
            cursor.close();
            return Uri.parse(uri);
        } finally {

        }
    }

    // provides the basename
    public static String getName(Uri uri){
        if(uri!=null) {
            // note that getLastPathSegment() treats '#' as a fragment delimiter: it does not only
            // truncate the last segment (i.e. for /toto/tata/agent#327.mp4 provide only agent), it also
            // drops everything after a '#' appearing in an *earlier* segment (i.e. a folder literally
            // named "#") since the fragment then consumes the remainder of the URI. Work on the raw
            // string form instead (like removeLastSegment()) so a literal '#' anywhere in the path is
            // treated as a normal character; avoid encodeUri() here since it would double-encode
            // already percent-encoded content:// document ids.
            String str = uri.toString();
            int queryIndex = str.indexOf('?');
            if (queryIndex >= 0) {
                str = str.substring(0, queryIndex);
            }
            if (str.endsWith("/")) {
                str = str.substring(0, str.length() - 1);
            }
            int lastSlash = str.lastIndexOf('/');
            String name = (lastSlash >= 0 && lastSlash < str.length() - 1) ? Uri.decode(escapeInvalidPercentEncoding(str.substring(lastSlash + 1))) : null;
            if (name == null || name.isEmpty()) {
                if (str.lastIndexOf("/") >= 0 && str.lastIndexOf("/") < (str.length() - 1))
                    name = str.substring(str.lastIndexOf("/") + 1);
                else
                    name = str;
            }
            if(name!=null&&"content".equals(uri.getScheme())){
                String[] parts = name.split(":");
                name = parts[parts.length-1];

            }
            return name;
        }
        return null;
    }

    public static String getName(String file) {
        if (log.isDebugEnabled()) log.debug("getName input: {}", file);
        if (file.lastIndexOf(SEPARATOR) >= 0 && file.lastIndexOf(SEPARATOR) < (file.length() - 1))
            file = file.substring(file.lastIndexOf(SEPARATOR) + 1);
        if (log.isDebugEnabled()) log.debug("getName result: {}", file);
        return file;
    }

    public static boolean isSlowRemote(Uri uri) {
        return "ftps".equals(uri.getScheme())||"ftp".equals(uri.getScheme())||
                "sftp".equals(uri.getScheme())||"sshj".equals(uri.getScheme())||
                "webdav".equals(uri.getScheme())||"webdavs".equals(uri.getScheme());
    }

    // TODO: when adding new share check also in VideoOpenHelper the _id increment due to 1e9 android 13 change
    public static boolean isNetworkShare(Uri uri) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null) {
            return false;
        }
        String normalized = scheme.toLowerCase(Locale.ROOT);
        return "smb".equals(normalized) ||
                "upnp".equals(normalized) ||
                "ftps".equals(normalized) || "ftp".equals(normalized) || "sftp".equals(normalized) ||
                "webdav".equals(normalized) || "webdavs".equals(normalized) ||
                "smbj".equals(normalized) || "sshj".equals(normalized);
    }

    public static boolean isNetworkShare(String path) {
        return isNetworkShare(Uri.parse(path));
    }

    /**
     * returns true if is really on a share (for example smb://quatro/sda(...) or ftp://bla.fr(...))
     * @param parent
     * @return
     */
    public static boolean isOnAShare(Uri parent) {
        return "smb".equals(parent.getScheme())&&parent.getPath()!=null
                &&!parent.getPath().equals("/")
                &&!parent.getPath().isEmpty()||
                !"smb".equals(parent.getScheme());
    }

    // get sharename for a smb uri i.e. get first path after hostname
    public static String getShareName(Uri uri) {
        if (uri == null) return null;
        // need to encode uri to escape problematic caracters like '#'
        List<String> pathSegments = encodeUri(uri).getPathSegments();
        if (pathSegments != null && !pathSegments.isEmpty()) {
            if (log.isDebugEnabled()) log.debug("getShareName: uri={} -> {} -> {}", uri, Arrays.toString(pathSegments.toArray()), pathSegments.get(0));
            return pathSegments.get(0);
        } else {
            log.warn("getShareName: returns null since getPathSegments is null for uri={}", uri);
        }
        return null;
    }

    // get filePath for a smb uri i.e. get all path after hostname and sharename
    public static String getFilePath(Uri uri) {
        if (uri == null) return null;
        // need to encode uri to escape problematic caracters like '#'
        Uri encodedUri = encodeUri(uri);
        List<String> pathSegments = encodedUri.getPathSegments();
        if (pathSegments != null && !pathSegments.isEmpty()) {
            List<String> pathSegmentsWithoutFirst = pathSegments.subList(1, pathSegments.size());
            String filePath = "/" + String.join("/", pathSegmentsWithoutFirst);
            if (log.isDebugEnabled()) log.debug("getFilePath: uri={} -> {} -> {}", uri, Arrays.toString(pathSegmentsWithoutFirst.toArray()), filePath);
            return filePath;
        }
        if (pathSegments != null && pathSegments.isEmpty()) return "/";
        return null;
    }

    public static String getParentDirectoryPath(String inputPath) {
        String parentDirectory = "";
        String regEx = "(.*\\/)[^\\/]+$";
        Pattern regexPattern = Pattern.compile(regEx);
        Matcher match = regexPattern.matcher(inputPath);
        if (match.find()) parentDirectory = match.group(1);
        return parentDirectory;
    }

    public static Uri encodeUri(Uri uri) {
        String uriString = uri.toString();
        StringBuilder uriEncodedString = new StringBuilder();
        if (uri.getScheme() != null) {
            uriEncodedString.append(uri.getScheme()).append("://");
            uriString = uriString.substring((uri.getScheme() + "://").length());
            // Extract the authority (host:port) to not recode the : in the port
            int slashIndex = uriString.indexOf('/');
            String authority;
            if (slashIndex != -1) {
                authority = uriString.substring(0, slashIndex);
                uriString = uriString.substring(slashIndex); // starts with '/'
            } else {
                authority = uriString;
                uriString = "";
            }
            if (authority.contains(":")) {
                String[] parts = authority.split(":", 2);
                uriEncodedString.append(parts[0]).append(":").append(parts[1]); // Keep the port as is
            } else {
                uriEncodedString.append(authority);
            }
        }
        boolean endsWithSlash = uriString.endsWith("/");
        String[] segments = uriString.split("/");
        int count = 0;
        for (String seg : segments) {
            if (seg.isEmpty()) {
                continue;
            }
            uriEncodedString.append("/").append(Uri.encode(Uri.decode(escapeInvalidPercentEncoding(seg))));
            count++;
        }
        if (endsWithSlash) {
            uriEncodedString.append("/");
        }
        if (log.isDebugEnabled()) log.debug("encodeUri: results in uriEncodedString={}", uriEncodedString);
        return Uri.parse(uriEncodedString.toString());
    }

    public static String decodeUri(Uri uri) {
        if (uri == null) return null;
        String uriString = uri.toString();
        StringBuilder uriDecodedString = new StringBuilder();
        if (uri.getScheme() != null) {
            uriDecodedString.append(uri.getScheme()).append("://");
            uriString = uriString.substring((uri.getScheme() + "://").length());
            int slashIndex = uriString.indexOf('/');
            String authority;
            if (slashIndex != -1) {
                authority = uriString.substring(0, slashIndex);
                uriString = uriString.substring(slashIndex);
            } else {
                authority = uriString;
                uriString = "";
            }
            uriDecodedString.append(authority);
        }
        boolean endsWithSlash = uriString.endsWith("/");
        String[] segments = uriString.split("/");
        int count = 0;
        for (String seg : segments) {
            if (seg.isEmpty()) {
                continue;
            }
            uriDecodedString.append("/").append(Uri.decode(escapeInvalidPercentEncoding(seg)));
            count++;
        }
        if (endsWithSlash) {
            uriDecodedString.append("/");
        }
        if (log.isDebugEnabled()) log.debug("decodeUri: results in uriDecodedString={}", uriDecodedString);
        return uriDecodedString.toString();
    }

    /**
     * Escapes only the characters that are meaningful to {@link Uri} parsing ('%', '#', '?') so
     * that names containing them survive a parse/format round trip. Everything else (spaces,
     * brackets, ...) is kept literal: those characters are valid in a path and must stay
     * unencoded to remain identical to the paths already stored in the media database and to
     * what remote servers expect.
     */
    public static String escapeUriPathDelimiters(String name) {
        if (name == null) return null;
        return name.replace("%", "%25").replace("#", "%23").replace("?", "%3F");
    }

    /**
     * Escapes a '%' that does not begin a valid two-hex-digit escape sequence, repairing raw
     * legacy names such as "100% Quality.mkv" before decoding. A raw '%' followed by two hex
     * digits is ambiguous and is left unchanged; legacy rows in that form require a reindex.
     */
    public static String escapeInvalidPercentEncoding(String value) {
        if (value == null) return null;
        if (value.indexOf('%') < 0) return value;
        return INVALID_PERCENT_ENCODING.matcher(value).replaceAll("%25");
    }

    /**
     * Returns the path text stored in MediaStore's _data column for the supplied URI. A
     * file-scheme URI is decoded; a scheme-less value is already a raw _data path and is
     * returned unchanged; any other scheme is returned verbatim. Legacy raw names containing
     * a '%' followed by two hex digits remain ambiguous and require a reindex.
     */
    public static String getMediaDbPath(Uri uri) {
        if (uri == null) return null;
        String scheme = uri.getScheme();
        if ("file".equals(scheme)) {
            return removeFileSlashSlash(decodeUri(uri));
        }
        return uri.toString();
    }

    public static Uri buildChildUri(Uri parent, String childName){
        if("content".equals(parent.getScheme())){
            return Uri.parse(DocumentUriBuilder.buildDocumentUriUsingTree(parent).toString()+Uri.encode("/")+childName);
        }
        // appendEncodedPath (and not appendPath, which would percent-encode the name) keeps spaces
        // and other benign characters literal, only escaping the URI delimiters
        return parent.buildUpon().fragment(null).appendEncodedPath(escapeUriPathDelimiters(childName)).build();
    }

    // dump intent into string for debug purposes
    @SuppressWarnings("deprecation") // bundle.get: debug dumping only
    public static String intentToString(Intent intent) {
        if (intent == null)
            return "";
        StringBuilder stringBuilder = new StringBuilder("Package: ")
                .append(intent.getPackage())
                .append("; action: ")
                .append(intent.getAction())
                .append("; type: ")
                .append(intent.getType())
                .append("; component: ")
                .append(intent.getComponent())
                .append("; data string: ")
                .append(intent.getDataString())
                .append("; extras: ");
        Bundle extras = intent.getExtras();
        if (extras == null)
            stringBuilder.append(" null");
        else if (extras.isEmpty())
            stringBuilder.append(" not null but empty");
        else
            for (String key : intent.getExtras().keySet())
                stringBuilder.append(key).append("=").append(intent.getExtras().get(key)).append(", ");
        stringBuilder.append( " categories: ");
        Set<String> categories = intent.getCategories();
        if (categories == null)
            stringBuilder.append(" null");
        else if (categories.isEmpty())
            stringBuilder.append(" not null but empty");
        else
            for (String category : categories)
                stringBuilder.append(category).append(", ");
        return stringBuilder.toString();
    }

    // dump database to storage
    public static void backupDatabase(Context context, String dbFileName) {
        try {
            File sdCard = context.getExternalFilesDir(null);
            // dump into /sdcard/Android/data/org.courville.nova/files
            File dataDir = Environment.getDataDirectory();

            String packageName = context.getApplicationInfo().packageName;

            if (sdCard.canWrite()) {
                String currentDbPath = String.format(Locale.ROOT, "//data//%s//databases//%s",
                        packageName, dbFileName);
                String backupDbPath = String.format(Locale.ROOT, "%s-%s", packageName, dbFileName);
                File currentDb = new File(dataDir, currentDbPath);
                File backupDb = new File(sdCard, backupDbPath);

                if (currentDb.exists()) {
                    FileChannel src = new FileInputStream(currentDb).getChannel();
                    FileChannel dst = new FileOutputStream(backupDb).getChannel();
                    dst.transferFrom(src, 0, src.size());
                    src.close();
                    dst.close();
                }
            }
        } catch (Exception e) {
            throw new Error(e);
        }
    }

    // returns permissions listed in the manifest file
    public static String[] getPermissions(Context context) {
        try {
            return context
                    .getPackageManager()
                    .getPackageInfo(context.getPackageName(), PackageManager.GET_PERMISSIONS)
                    .requestedPermissions;
        } catch (PackageManager.NameNotFoundException e) {
            log.error("getPermissions: caught PackageManager.NameNotFoundException", e);
            return new String[0];
        }
    }

    // checks if permission listed in the manifest file
    public static boolean hasPermission(String permission, Context context) {
        return Arrays.asList(getPermissions(context)).contains(permission);
    }

    public static boolean hasManageExternalStoragePermission(Context context) {
        return hasPermission("android.permission.MANAGE_EXTERNAL_STORAGE", context);
    }

    // canManageExternalStorage does say if it can have full storage access but not if read/write permission is granted!
    // do not rely only on hasManageExternalStoragePermission since on ADTV12 you can have MANAGE_EXTERNAL_STORAGE in manifest but no way to grant it via ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION
    public static boolean canManageExternalStorage() {
        boolean result;
        if (Build.VERSION.SDK_INT<Build.VERSION_CODES.M) {
            if (log.isTraceEnabled()) log.trace("canManageExternalStorage: API<23 -> true");
            return true;
        } else {
            if(Build.VERSION.SDK_INT>=30) {
                result = Environment.isExternalStorageManager();
                if (log.isTraceEnabled()) log.trace("canManageExternalStorage: API>=30 -> {}", result);
                return result;
            } else {
                if (log.isTraceEnabled()) log.trace("canManageExternalStorage: 23<=API<=29 -> true");
                return true;
            }
        }
    }

    public static boolean canReadExternalStorage(Context context) {
        boolean result = false;
        Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + context.getPackageName()));
        boolean externalStoragePermissionGrantable = intent.resolveActivity(context.getPackageManager()) != null;
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.M) {
            if (log.isDebugEnabled()) log.debug("canReadExternalStorage: API<23 -> true");
            return true;
        } else {
            if (Build.VERSION.SDK_INT>29 && hasManageExternalStoragePermission(context) && externalStoragePermissionGrantable) {
                result = Environment.isExternalStorageManager();
                if (log.isDebugEnabled()) log.debug("canReadExternalStorage: API>29 -> {}", result);
                return result;
            } else {
                if(Build.VERSION.SDK_INT<33) {
                    result = ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
                    if (log.isDebugEnabled()) log.debug("canReadExternalStorage: 22<API<30 -> {}", result);
                } else {
                    result = ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED;
                    if (log.isDebugEnabled()) log.debug("canReadExternalStorage: 32<API -> {}", result);
                }
                return result;
            }
        }
    }

    public static void caughtException(Throwable e, String method, String exceptionType) {
        if (log.isTraceEnabled()) log.error("{}: caught {} ", method, exceptionType, e);
        else log.warn("{}: caught {} ({})", method, exceptionType, e != null ? e.toString() : "null");
    }
}
