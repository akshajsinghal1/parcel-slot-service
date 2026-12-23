package dev.akshaj.parcelslots.slot;

public record HubView(String id, String name, String timeZone, int slotCapacity) {

    static HubView from(Hub hub) {
        return new HubView(hub.getId(), hub.getName(), hub.getTimeZone(), hub.getSlotCapacity());
    }
}
