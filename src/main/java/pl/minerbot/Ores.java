package pl.minerbot;

import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.Items;

public enum Ores {
    IRON("Żelazo", new Block[]{Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE},
            new Item[]{Items.RAW_IRON, Items.IRON_ORE, Items.DEEPSLATE_IRON_ORE, Items.IRON_INGOT}),
    COPPER("Miedź", new Block[]{Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE},
            new Item[]{Items.RAW_COPPER, Items.COPPER_ORE, Items.DEEPSLATE_COPPER_ORE, Items.COPPER_INGOT}),
    COAL("Węgiel", new Block[]{Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE},
            new Item[]{Items.COAL, Items.COAL_ORE, Items.DEEPSLATE_COAL_ORE}),
    DIAMOND("Diament", new Block[]{Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE},
            new Item[]{Items.DIAMOND, Items.DIAMOND_ORE, Items.DEEPSLATE_DIAMOND_ORE}),
    REDSTONE("Redstone", new Block[]{Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE},
            new Item[]{Items.REDSTONE, Items.REDSTONE_ORE, Items.DEEPSLATE_REDSTONE_ORE}),
    LAPIS("Lapis", new Block[]{Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE},
            new Item[]{Items.LAPIS_LAZULI, Items.LAPIS_ORE, Items.DEEPSLATE_LAPIS_ORE}),
    QUARTZ("Kwarc", new Block[]{Blocks.NETHER_QUARTZ_ORE},
            new Item[]{Items.QUARTZ, Items.NETHER_QUARTZ_ORE});

    public final String label;
    public final Block[] blocks;
    /** Przedmioty, które ta ruda daje / które można sprzedać w sklepie. */
    public final Item[] items;

    Ores(String label, Block[] blocks, Item[] items) {
        this.label = label;
        this.blocks = blocks;
        this.items = items;
    }
}
