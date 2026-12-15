package com.example.screenrecorder;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.screenrecorder.social.SocialAccount;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;

public class SocialAccountsAdapter extends RecyclerView.Adapter<SocialAccountsAdapter.ViewHolder> {

    public interface AccountActionListener {
        void onSetDefault(SocialAccount account);
        void onEdit(SocialAccount account);
        void onDelete(SocialAccount account);
    }

    private final List<SocialAccount> items = new ArrayList<>();
    private final AccountActionListener listener;

    public SocialAccountsAdapter(AccountActionListener listener) {
        this.listener = listener;
    }

    public void submitList(List<SocialAccount> newItems) {
        items.clear();
        if (newItems != null) {
            items.addAll(newItems);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_social_account, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        SocialAccount acc = items.get(position);
        holder.tvPlatformBadge.setText(acc.platform.displayName);
        holder.tvPlatformBadge.setBackgroundColor(acc.platform.brandColor);
        holder.tvAccountName.setText(acc.accountName);
        holder.tvDefaultBadge.setVisibility(acc.isDefault ? View.VISIBLE : View.GONE);
        holder.btnSetDefault.setVisibility(acc.isDefault ? View.GONE : View.VISIBLE);

        String infoText;
        if (acc.hasStreamKey()) {
            String maskedKey = acc.streamKey.length() > 4
                    ? "••••" + acc.streamKey.substring(acc.streamKey.length() - 4)
                    : "••••";
            infoText = acc.rtmpUrl + "  •  Key: " + maskedKey;
        } else {
            infoText = "Connected via " + acc.platform.displayName + " App (No credentials needed)";
        }
        holder.tvRtmpInfo.setText(infoText);
        holder.btnEditAccount.setVisibility(acc.hasStreamKey() ? View.VISIBLE : View.GONE);

        holder.btnSetDefault.setOnClickListener(v -> listener.onSetDefault(acc));
        holder.btnEditAccount.setOnClickListener(v -> listener.onEdit(acc));
        holder.btnDeleteAccount.setOnClickListener(v -> listener.onDelete(acc));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView tvPlatformBadge;
        final TextView tvAccountName;
        final TextView tvDefaultBadge;
        final TextView tvRtmpInfo;
        final MaterialButton btnSetDefault;
        final MaterialButton btnEditAccount;
        final MaterialButton btnDeleteAccount;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            tvPlatformBadge = itemView.findViewById(R.id.tvPlatformBadge);
            tvAccountName = itemView.findViewById(R.id.tvAccountName);
            tvDefaultBadge = itemView.findViewById(R.id.tvDefaultBadge);
            tvRtmpInfo = itemView.findViewById(R.id.tvRtmpInfo);
            btnSetDefault = itemView.findViewById(R.id.btnSetDefault);
            btnEditAccount = itemView.findViewById(R.id.btnEditAccount);
            btnDeleteAccount = itemView.findViewById(R.id.btnDeleteAccount);
        }
    }
}
