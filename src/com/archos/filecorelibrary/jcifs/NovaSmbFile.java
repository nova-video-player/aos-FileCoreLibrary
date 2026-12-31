// Copyright 2021 Courville Software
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

package com.archos.filecorelibrary.jcifs;

import com.archos.filecorelibrary.NetworkHost;

import static com.archos.filecorelibrary.samba.SambaDiscovery.dumpShareNameResolver;
import static com.archos.filecorelibrary.samba.SambaDiscovery.getIpFromShareName;

import android.net.Uri;

import com.archos.filecorelibrary.FileUtils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.MalformedURLException;

import org.codelibs.jcifs.smb.CIFSContext;
import org.codelibs.jcifs.smb.impl.SmbFile;

// this class contains both the original URI with shareName and not IP and smbFile derived from IP based uri
// purpose is to preserve shareName based listing for indexing since IP for a shareName can change

public class NovaSmbFile {
    SmbFile smbFile;
    Uri originalUri;
    String shareIP;
    String shareName;

    private static final Logger log = LoggerFactory.getLogger(NovaSmbFile.class);

    public static String getIpUriString(Uri uri) {
        String shareName = NetworkHost.uriHost(uri);
        if (log.isTraceEnabled()) log.trace("getIpUriString: uri {}, shareName {}, shareNameIp {}", uri, shareName, getIpFromShareName(shareName));
        if (log.isTraceEnabled()) log.trace("getIpUriString: shareNameResolver hashtable {}", dumpShareNameResolver());
        String shareNameIP = getIpFromShareName(shareName);
        String decodedUri = FileUtils.decodeUri(uri);
        if (shareNameIP == null) return decodedUri;
        else return NetworkHost.replaceHost(decodedUri, shareName, shareNameIP);
    }

    public String getCanonicalPath() {
        return NetworkHost.replaceHost(smbFile.getCanonicalPath(), shareIP, shareName);
    }

    public String getName() {
        return NetworkHost.replaceLeadingHost(smbFile.getName(), shareIP, shareName);
    }

    public NovaSmbFile(Uri uri, CIFSContext cifsContext) throws MalformedURLException {
        originalUri = uri;
        shareName = NetworkHost.uriHost(uri);
        if (log.isTraceEnabled()) log.trace("NovaSmbFile: shareNameResolver hashtable {}", dumpShareNameResolver());
        String shareNameIP = getIpFromShareName(shareName);
        if (log.isTraceEnabled()) log.trace("NovaSmbFile: uri {}, shareName {}, shareNameIP {}", uri, shareName, shareNameIP);
        String uriDecoded = FileUtils.decodeUri(uri);
        if (shareNameIP == null) {
            smbFile = new SmbFile(uriDecoded, cifsContext);
            shareIP = shareName;
        } else {
            shareIP = shareNameIP;
            smbFile = new SmbFile(NetworkHost.replaceHost(uriDecoded, shareName, shareIP), cifsContext);
        }
    }
}
