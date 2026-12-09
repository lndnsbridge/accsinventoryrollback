package dev.accs.inventoryrollback;

import net.minecraft.entity.player.*;
import net.minecraft.inventory.*;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.*;
import net.minecraft.screen.slot.*;
import net.minecraft.server.network.ServerPlayerEntity;
import java.util.function.IntConsumer;

/** The server never delegates any packet click to vanilla item-moving logic. */
public final class LockedScreen extends ScreenHandler {
    private final IntConsumer click;
    public LockedScreen(int id,PlayerInventory player,Inventory display,IntConsumer click) {
        super(ScreenHandlerType.GENERIC_9X6,id);this.click=click;
        for(int row=0;row<6;row++)for(int x=0;x<9;x++)addSlot(new LockedSlot(display,row*9+x,8+x*18,18+row*18));
        for(int row=0;row<3;row++)for(int x=0;x<9;x++)addSlot(new LockedSlot(player,row*9+x+9,8+x*18,140+row*18));
        for(int x=0;x<9;x++)addSlot(new LockedSlot(player,x,8+x*18,198));
    }
    @Override public boolean canUse(PlayerEntity p) {return p instanceof ServerPlayerEntity staff && InventoryRollbackMod.allowed(staff);}
    @Override public ItemStack quickMove(PlayerEntity p,int slot) {return ItemStack.EMPTY;}
    @Override public boolean canInsertIntoSlot(ItemStack stack,Slot slot) {return false;}
    @Override public void onSlotClick(int slot,int button,SlotActionType action,PlayerEntity p) {
        if(!canUse(p)){((ServerPlayerEntity)p).closeHandledScreen();return;}
        if(slot>=0 && slot<54 && action==SlotActionType.PICKUP && button==0 && getCursorStack().isEmpty()) click.accept(slot);
        // Reconcile all client prediction including shift/number/drag/throw/clone/double clicks.
        if(p.currentScreenHandler==this) syncState();
    }
    private static final class LockedSlot extends Slot {
        LockedSlot(Inventory inv,int i,int x,int y){super(inv,i,x,y);}
        @Override public boolean canInsert(ItemStack s){return false;}
        @Override public boolean canTakeItems(PlayerEntity p){return false;}
    }
}
