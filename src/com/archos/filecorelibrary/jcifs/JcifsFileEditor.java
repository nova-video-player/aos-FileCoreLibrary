// Copyright 2017 Archos SA
// Copyright 2019 Courville Software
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

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.MalformedURLException;
import java.net.UnknownHostException;

import org.codelibs.jcifs.smb.impl.SmbException;
import org.codelibs.jcifs.smb.impl.SmbFile;
import org.codelibs.jcifs.smb.impl.SmbFileInputStream;
import org.codelibs.jcifs.smb.impl.SmbFileOutputStream;

import com.archos.filecorelibrary.FileEditor;
import com.archos.filecorelibrary.FileUtils;

import android.net.Uri;
import android.util.Log;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static com.archos.filecorelibrary.FileUtils.caughtException;
import static com.archos.filecorelibrary.jcifs.JcifsUtils.getSmbFile;

public class JcifsFileEditor extends FileEditor{

    private static final Logger log = LoggerFactory.getLogger(JcifsFileEditor.class);

    public JcifsFileEditor(Uri uri) {
        super(uri);
    }

    @Override
    public boolean touchFile() {
        return false;
    }

    @Override
    public boolean mkdir() {
        try {
            getSmbFile(mUri).smbFile.mkdir();
            return true;
        } catch (SmbException e) {
            caughtException(e, "JcifsFileEditor:mkdir", "SmbException in mkdir " + mUri);
        } catch (MalformedURLException e) {
            caughtException(e, "JcifsFileEditor:mkdir", "MalformedURLException in mkdir " + mUri);
        }
        return false;
    }

    @Override
    public long length() throws IOException {
        // Use a fresh file handle so a failed listing lookup is not reused.
        try (SmbFile file = getSmbFile(mUri).smbFile) {
            return file.length();
        }
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return new SmbFileInputStream(getSmbFile(mUri).smbFile);
    }

    @Override
    public InputStream getInputStream(long from) throws Exception {
        InputStream is = new SmbFileInputStream(getSmbFile(mUri).smbFile);
        is.skip(from);
        return is;
    }

    @Override
    public OutputStream getOutputStream() throws SmbException, MalformedURLException, UnknownHostException {
        return new SmbFileOutputStream(getSmbFile(mUri).smbFile);
    }

    @Override
    public Boolean delete() throws Exception {
        SmbFile smbFile = getSmbFile(mUri).smbFile;
        if (smbFile.isFile() || smbFile.isDirectory())
            getSmbFile(mUri).smbFile.delete();
        return null;
    }

    @Override
    public boolean rename(String newName) {
        try {
            SmbFile from = getSmbFile(mUri).smbFile;
            if (from != null) {
                Uri toUri = FileUtils.buildChildUri(FileUtils.getParentUrl(mUri), newName);
                SmbFile to = getSmbFile(toUri).smbFile;
                if (log.isDebugEnabled()) log.debug("rename: {} to {}", from, to);
                if (to != null) {
                    from.renameTo(to);
                    return true;
                }
            }
        } catch (SmbException e) {
            caughtException(e, "JcifsFileEditor:rename", "SmbException in rename " + mUri + " into " + newName);
        } catch (MalformedURLException e) {
            caughtException(e, "JcifsFileEditor:rename", "MalformedURLException in rename "  + mUri + " into " + newName);
        }
        return false;
    }

    @Override
    public boolean move(Uri uri) {
        return false;
    }

    @Override
    public boolean exists() {
        if (log.isTraceEnabled()) log.trace("exists: check {}", mUri);
        try {
            SmbFile sf = getSmbFile(mUri, JcifsUtils.ProbeUse.SCAN).smbFile;
            if (sf != null) {
                boolean doesItExist = sf.exists();
                if (log.isTraceEnabled()) {
                    if (doesItExist) log.trace("exists: {} exists", mUri);
                    else if (log.isTraceEnabled()) log.trace("exists: {} does not exist", mUri);
                }
                return doesItExist;
                //return sf.exists();
            } else {
                log.warn("exists: getSmbFile returned null!");
            }
        } catch (SmbException e) {
            caughtException(e, "JcifsFileEditor:exists", "SmbException in exists for " + mUri);
        } catch (MalformedURLException e) {
            caughtException(e, "JcifsFileEditor:exists", "MalformedURLException in exists " + mUri);
        }
        return false;
    }

}
