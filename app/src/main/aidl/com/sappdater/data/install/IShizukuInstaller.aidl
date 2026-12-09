package com.sappdater.data.install;

import android.os.ParcelFileDescriptor;

interface IShizukuInstaller {
    String installApkFromFd(in ParcelFileDescriptor pfd, long sizeBytes);
}
