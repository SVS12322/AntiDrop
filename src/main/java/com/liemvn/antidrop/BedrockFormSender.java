package com.liemvn.antidrop;

import org.bukkit.entity.Player;

public interface BedrockFormSender {

    boolean send(Player player, String title, String content,
                 String confirmText, String cancelText,
                 Runnable onConfirm, Runnable onCancel);
}