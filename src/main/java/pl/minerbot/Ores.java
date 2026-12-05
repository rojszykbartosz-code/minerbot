package pl.minerbot;

import net.minecraft.block.Block;
import net.minecraft.block.Blocks;

public enum Ores {
    IRON("Żelazo", Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE),
    COPPER("Miedź", Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE),
    COAL("Węgiel", Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE),
    DIAMOND("Diament", Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE),
    REDSTONE("Redstone", Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE),
    LAPIS("Lapis", Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE),
    QUARTZ("Kwarc", Blocks.NETHER_QUARTZ_ORE);

    public final String label;
    public final Block[] blocks;

    Ores(String label, Block... blocks) {
        this.label = label;
        this.blocks = blocks;
    }
}
