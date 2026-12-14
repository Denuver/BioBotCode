/*
 * BioBot / BotLink - Copyright (c) 2026 Denuver (https://github.com/Denuver)
 * All rights reserved. Copying, redistributing or passing this code off as your own is prohibited. See LICENSE.txt.
 */
package com.furry.imagearmor.biobot.client;

import net.fabricmc.fabric.api.datagen.v1.DataGeneratorEntrypoint;
import net.fabricmc.fabric.api.datagen.v1.FabricDataGenerator;

public class BiobotDataGenerator implements DataGeneratorEntrypoint {

    @Override
    public void onInitializeDataGenerator(FabricDataGenerator fabricDataGenerator) {
        FabricDataGenerator.Pack pack = fabricDataGenerator.createPack();
    }
}
