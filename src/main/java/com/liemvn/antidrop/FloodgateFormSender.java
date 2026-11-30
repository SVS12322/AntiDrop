package com.liemvn.antidrop;

import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.floodgate.api.player.FloodgatePlayer;

/**
 * Only loaded when the Floodgate plugin is present. Keeping the Floodgate and
 * Cumulus imports in this separate class means AntiDrop still loads on servers
 * without Floodgate.
 */
public final class FloodgateFormSender implements BedrockFormSender {

    @Override
    public boolean send(Player player, String title, String content,
                        String confirmText, String cancelText,
                        Runnable onConfirm, Runnable onCancel) {
        try {
            FloodgatePlayer floodgatePlayer = FloodgateApi.getInstance().getPlayer(player.getUniqueId());
            if (floodgatePlayer == null) {
                return false;
            }

            SimpleForm form = SimpleForm.builder()
                    .title(title)
                    .content(content)
                    .button(confirmText)
                    .button(cancelText)
                    .validResultHandler(response -> {
                        if (response.clickedButtonId() == 0) {
                            onConfirm.run();
                        } else {
                            onCancel.run();
                        }
                    })
                    .closedOrInvalidResultHandler(onCancel)
                    .build();

            return floodgatePlayer.sendForm(form);
        } catch (Throwable exception) {
            return false;
        }
    }
}