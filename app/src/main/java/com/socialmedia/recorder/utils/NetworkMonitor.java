package com.socialmedia.recorder.utils;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;

import androidx.annotation.NonNull;

/**
 * Monitors active network connectivity and transport type (Wi-Fi / Cellular) for live streaming stability.
 */
public class NetworkMonitor {
    public interface Listener {
        void onNetworkChanged(boolean connected, @NonNull String label);
    }

    private final ConnectivityManager connectivityManager;
    private final Listener listener;
    private ConnectivityManager.NetworkCallback callback;

    public NetworkMonitor(@NonNull Context context, @NonNull Listener listener) {
        this.connectivityManager = (ConnectivityManager) context.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
        this.listener = listener;
    }

    public void start() {
        notifyCurrentState();
        if (connectivityManager == null || callback != null) {
            return;
        }
        callback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                notifyCurrentState();
            }

            @Override
            public void onLost(@NonNull Network network) {
                notifyCurrentState();
            }

            @Override
            public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities caps) {
                notifyFromCapabilities(caps);
            }
        };
        NetworkRequest request = new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build();
        connectivityManager.registerNetworkCallback(request, callback);
    }

    public void stop() {
        if (connectivityManager != null && callback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(callback);
            } catch (Exception ignored) {
            }
            callback = null;
        }
    }

    public void notifyCurrentState() {
        if (connectivityManager == null) {
            listener.onNetworkChanged(false, "Unavailable");
            return;
        }
        Network active = connectivityManager.getActiveNetwork();
        NetworkCapabilities caps = active != null ? connectivityManager.getNetworkCapabilities(active) : null;
        notifyFromCapabilities(caps);
    }

    private void notifyFromCapabilities(NetworkCapabilities caps) {
        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            listener.onNetworkChanged(false, "Offline");
            return;
        }
        String label = "Online";
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            label = "Wi-Fi";
        } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            label = "Cellular";
        } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            label = "Ethernet";
        }
        listener.onNetworkChanged(true, label);
    }
}
