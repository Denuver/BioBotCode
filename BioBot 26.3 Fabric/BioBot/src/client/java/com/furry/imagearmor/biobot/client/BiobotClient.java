/*
 * BioBot / BotLink - Copyright (c) 2026 Denuver (https://github.com/Denuver)
 * All rights reserved. Copying, redistributing or passing this code off as your own is prohibited. See LICENSE.txt.
 */
package com.furry.imagearmor.biobot.client;

import net.fabricmc.api.ClientModInitializer;

public class BiobotClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        new BotLink().init();
    }
}
