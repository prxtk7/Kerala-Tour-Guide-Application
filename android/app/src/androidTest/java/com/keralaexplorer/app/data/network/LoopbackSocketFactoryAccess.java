package com.keralaexplorer.app.data.network;

import javax.net.SocketFactory;

/** Exposes the test-only {@link LoopbackSocketFactory} to other test packages. */
public final class LoopbackSocketFactoryAccess {

    private LoopbackSocketFactoryAccess() {
    }

    public static SocketFactory create(int port) {
        return new LoopbackSocketFactory(port);
    }
}
