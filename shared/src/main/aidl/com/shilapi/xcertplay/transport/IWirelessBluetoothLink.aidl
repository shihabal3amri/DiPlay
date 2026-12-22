// Contract with a head unit's own Bluetooth link app; see docs/BLUETOOTH_LINK.md.
// Transaction order is part of the contract: only append.
package com.shilapi.xcertplay.transport;

import android.os.ParcelFileDescriptor;

interface IWirelessBluetoothLink {
    /** Contract version, 1. */
    int version();
    /** The head unit's own Bluetooth address, AA:BB:CC:DD:EE:FF. */
    String localAddress();
    /** Addresses of the iPhones the head unit can reach now. */
    String[] phoneAddresses();
    /** The name to show for one of them, or null. */
    String phoneName(String address);
    /**
     * Opens the iAP2 channel to that iPhone and returns one end of a connected stream socket.
     * Blocks until the channel is open. The channel ends when either end of the socket is closed.
     */
    ParcelFileDescriptor open(String address);
}
