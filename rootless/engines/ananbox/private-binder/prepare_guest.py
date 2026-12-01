#!/usr/bin/env python3
"""Source-only guest port. Never run this ROM against the host Binder driver."""
import argparse
import pathlib
import subprocess
import sys
import json

PIN = "11a019367623fa831bc6aba3d601a7a845bc01a5"
RULES = json.loads("[[\"libs/binder/ProcessState.cpp\",\"#include <binder/HostBinder.h>\\n\",\"\"],[\"libs/binder/ProcessState.cpp\",\"    HostBinder host(mDriverFD);\\n    return host.getSVMObj();\",\"    return getStrongProxyForHandle(0);\"],[\"libs/binder/ProcessState.cpp\",\"    // ananbox\\n#if 0\\n    IPCThreadState* ipc = IPCThreadState::self();\\n    {\\n        Parcel data, reply;\\n        // no interface token on this magic transaction\\n        data.writeString16(name);\\n        data.writeStrongBinder(caller);\\n        status_t result = ipc->transact(0 /*magic*/, 0, data, &reply, 0);\\n        if (result == NO_ERROR) {\\n            object = reply.readStrongBinder();\\n        }\\n    }\\n\\n    ipc->flushCommands();\\n#endif\\n\\n    HostBinder host(mDriverFD);\\n    object = host.getSVMObj();\\n    \\n\",\"    // Only the guest context manager is reachable through the private Binder driver.\\n    if (name != String16(\\\"default\\\")) return NULL;\\n    object = getStrongProxyForHandle(0);\\n\\n\"],[\"libs/binder/Parcel.cpp\",\"    writeInt64((((int64_t)getuid())<<32) | (int64_t)getpid());\\n\",\"\"],[\"libs/binder/Parcel.cpp\",\"    int64_t token = readInt64();\\n\",\"\"],[\"libs/binder/Parcel.cpp\",\"    IPCThreadState::self()->restoreCallingIdentity(token);\\n\",\"\"],[\"cmds/servicemanager/service_manager.c\",\"#include \\\"hostbinder.h\\\"\\n\",\"\"],[\"cmds/servicemanager/service_manager.c\",\"#if 0\\n    bs = binder_open(128*1024);\\n    if (!bs) {\\n        ALOGE(\\\"failed to open binder driver\\\\n\\\");\\n        return -1;\\n    }\\n#else\\n    bs = malloc(sizeof(*bs));\\n    publishSVM(bs);\\n#endif\\n\\n\",\"    bs = binder_open(128*1024);\\n    if (!bs) {\\n        ALOGE(\\\"failed to open private binder driver\\\\n\\\");\\n        return -1;\\n    }\\n    if (binder_become_context_manager(bs)) {\\n        ALOGE(\\\"failed to register private binder context manager\\\\n\\\");\\n        binder_close(bs);\\n        return -1;\\n    }\\n\\n\"],[\"cmds/servicemanager/service_manager.c\",\"    // ananbox: uid & pid token\\n    bio_get_uint32(msg);\\n    bio_get_uint32(msg);\\n\",\"\"],[\"cmds/servicemanager/service_manager.c\",\"    // ananbox: running as virtual servicemanager\\n#if 0\\n    if (txn->target.ptr != BINDER_SERVICE_MANAGER)\\n        return -1;\\n#endif\",\"    if (txn->target.ptr != BINDER_SERVICE_MANAGER)\\n        return -1;\"],[\"libs/binder/Android.mk\",\"    HostBinder.cpp \\\\\\n    HostBinderShim.cpp \\\\\\n    HostBinderShim30.cpp \\\\\\n    HostBinderShim31.cpp \\\\\\n    HostBinderShim35.cpp \\\\\\n    HostBinderShim36.cpp \\\\\",\"\"],[\"cmds/servicemanager/Android.mk\",\"LOCAL_SRC_FILES := service_manager.c binder.c hostbinder.cpp\",\"LOCAL_SRC_FILES := service_manager.c binder.c\"]]")

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("frameworks_native", type=pathlib.Path)
    parser.add_argument("--check", action="store_true", help="verify exact source anchors, without writing")
    args = parser.parse_args()
    root = args.frameworks_native.resolve()
    rev = subprocess.check_output(["git", "-C", str(root), "rev-parse", "HEAD"], text=True).strip()
    if rev != PIN:
        sys.exit("Unexpected frameworks/native commit: " + rev)
    pending = {}
    for rel, old, new in RULES:
        path = root / rel
        text = pending.get(path, path.read_text())
        if text.count(old) != 1:
            sys.exit("Missing or ambiguous source anchor: " + rel)
        pending[path] = text.replace(old, new, 1)
    if not args.check:
        for path, text in pending.items():
            path.write_text(text)
    print("Validated private guest Binder source changes in", len(pending), "files.")
    print("Source port only: a rebuilt ROM and private Binder runtime are required.")
if __name__ == "__main__":
    main()
