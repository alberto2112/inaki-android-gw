package dev.inaki.app.data.db

/** An ephemeral keeps the devices chosen in it (client-declared-tools S5). The ones there are have none. */
const val EPHEMERAL_DEVICES_MIGRATION = "ALTER TABLE `ephemerals` ADD COLUMN `devices` TEXT"
