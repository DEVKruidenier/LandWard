package io.github.devkruidenier.landward.gui;

import io.github.devkruidenier.landward.LandWardPlugin;
import io.github.devkruidenier.landward.claim.LandManager;
import io.github.devkruidenier.landward.command.LandCommand;
import io.github.devkruidenier.landward.integration.VanillaSpawnProtectionIntegration;
import io.github.devkruidenier.landward.model.ChunkPosition;
import io.github.devkruidenier.landward.storage.sqlite.SqliteLandStorage;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.event.inventory.*;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/** Real Bukkit inventories/click handlers, isolated claims and a synthetic viewer; no teleport allowed. */
public final class ChunkMapServerProbe {
    private Inventory top;
    private final boolean[] permission = {true};
    private final UUID owner = UUID.randomUUID();
    private final AtomicReference<Location> teleportTarget = new AtomicReference<>();
    private boolean allowTeleport;
    private String lastMessage;
    private int experience = 500;
    private Location location;
    private Player player;
    private int checks;
    public static CompletableFuture<Integer> run(LandWardPlugin plugin) throws Exception { return new ChunkMapServerProbe().verify(plugin); }
    private CompletableFuture<Integer> verify(LandWardPlugin plugin) throws Exception {
        location = new Location(Bukkit.getWorlds().getFirst(), 8, 80, 8);
        var bottom = Bukkit.createInventory(null, 36);
        player = (Player)Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class}, (proxy, method, args) -> switch(method.getName()) {
            case "getUniqueId" -> owner; case "getName" -> "MapProbe"; case "getWorld" -> location.getWorld();
            case "getLocation" -> location.clone(); case "getLocale" -> "en_us";
            case "hasPermission", "isOp" -> permission[0];
            case "isOnline" -> true;
            case "sendMessage" -> { if (args[0] instanceof String message) lastMessage = message; yield null; }
            case "getTotalExperience" -> experience;
            case "giveExp" -> { experience += (int) args[0]; yield null; }
            case "openInventory" -> { GuiLayout.forget(top); top = (Inventory)args[0]; yield view(top, bottom); }
            case "getOpenInventory" -> view(top, bottom);
            case "getInventory" -> null;
            case "teleport" -> {
                if (!allowTeleport) throw new AssertionError("Map must never teleport");
                teleportTarget.set((Location) args[0]);
                yield true;
            }
            case "teleportAsync" -> throw new AssertionError("Unexpected asynchronous teleport on Paper");
            case "closeInventory" -> null; case "hashCode" -> owner.hashCode(); case "equals" -> proxy == args[0];
            default -> method.getReturnType() == boolean.class ? false : method.getReturnType() == int.class ? 0 : null;
        });
        var previous = new HashMap<String,Object>();
        for (String path : List.of("claims.disabled-worlds","claims.maximum-chunks-per-land","claims.map-navigation-limit",
                "integrations.vanilla-spawn-protection.enabled","payments.mode","payments.experience-points-per-chunk")) {
            previous.put(path, plugin.getConfig().get(path));
        }
        Files.createDirectories(plugin.getDataFolder().toPath().resolve("probe"));
        var storage = new SqliteLandStorage(plugin.getDataFolder().toPath().resolve("probe").resolve(UUID.randomUUID()+".db"));
        try {
            plugin.getConfig().set("claims.disabled-worlds", List.of());
            plugin.getConfig().set("claims.maximum-chunks-per-land", 2);
            plugin.getConfig().set("claims.map-navigation-limit", 30);
            plugin.getConfig().set("integrations.vanilla-spawn-protection.enabled", false);
            plugin.getConfig().set("payments.mode", "free");
            storage.initialize(); var lands = new LandManager(storage); lands.load();
            var first = new ChunkPosition(location.getWorld().getUID(),0,0);
            var own = lands.create(owner,"Map Probe",first).land();
            var gui = new LandMapGui(plugin, lands);
            var command = new LandCommand(plugin, lands);
            var listener = new LandMapListener(plugin, command, lands);
            gui.open(player);
            check(top.getItem(45).getType() == Material.ARROW && top.getItem(53).getType() == Material.BARRIER,"Footer edges");
            check(GuiLayout.action(top,49) == -1,"Offset information is not a button");
            for (int slot : new int[]{46,52}) check(top.getItem(slot).getType()==Material.BLACK_STAINED_GLASS_PANE
                    && GuiLayout.action(top,slot)==-1,"Unused footer slots are black and blocked");
            check(holder().chunksBySlot().keySet().stream().allMatch(slot->slot<45),"Bottom row contains no chunk targets");
            for (int slot : new int[]{47,48,50,51}) check(GuiLayout.action(top,slot)==slot,"Direction stays in footer");
            var other = lands.create(UUID.randomUUID(),"Remote Land",new ChunkPosition(first.worldId(),100,100)).land();
            var disputed=new ChunkPosition(first.worldId(),101,100);
            var zoneChunk = new ChunkPosition(first.worldId(), 0, 1);
            var neighborChunk = new ChunkPosition(first.worldId(), 1, 1);
            var zone = lands.createSafeZone("First Zone", zoneChunk, Set.of()).land();
            var neighbor = lands.createSafeZone("Second Zone", neighborChunk, Set.of()).land();
            lands.renameSafeZone(zone.id(), "");
            lands.renameSafeZone(neighbor.id(), "");
            var steps = new Steps(plugin, listener, bottom);
            steps.click(51, 51, 47, 48, 50, 51);
            steps.check(() -> {
                check(holder().viewport().offsetX()==2,"Right moves east twice");
                check(holder().chunksBySlot().get(21).equals(new ChunkPosition(first.worldId(),1,0)),"Shifted claim target");
                plugin.getConfig().set("payments.mode", "experience");
                plugin.getConfig().set("payments.experience-points-per-chunk", 100);
            });
            steps.click(21);
            steps.check(() -> {
                check(lands.claimCount(own.id())==2 && holder().viewport().offsetX()==2,"Claim targets remote cell and retains viewport");
                check(experience==400, "A successful claim charges the configured experience points");
                plugin.getConfig().set("payments.mode", "free");
            });
            steps.click(22);
            steps.check(() -> check(lands.claimCount(own.id())==2,"Player claim limit respected"));
            steps.click(21);
            steps.check(() -> check(top.getHolder() instanceof UnclaimConfirmationHolder,"Remote unclaim confirmation"));
            steps.click(15);
            steps.check(() -> check(holder().viewport().offsetX()==2,"Cancel retains viewport"));
            steps.click(21, 11);
            steps.check(() -> check(lands.claimCount(own.id())==1 && holder().viewport().offsetX()==2,"Confirmed unclaim retains viewport"));
            for(int i=0;i<28;i++) steps.click(51);
            var atEdge = new AtomicReference<Inventory>();
            steps.check(() -> {
                check(holder().viewport().offsetX()==30 && top.getItem(51).getType()==Material.BLACK_STAINED_GLASS_PANE,"Bounded and disabled at east edge");
                check(Arrays.stream(top.getContents()).noneMatch(item -> item != null && item.getType()==Material.COMPASS),"No false remote compass");
                atEdge.set(top);
            });
            steps.click(51);
            steps.check(() -> {
                check(top == atEdge.get(), "Blocked movement does not reopen the map");
                plugin.getConfig().set("claims.map-navigation-limit",5);
            });
            steps.click(22);
            steps.check(() -> {
                check(holder().viewport().offsetX()==5 && lands.claimCount(own.id())==1,"Reduced limit clamps stale map before edits");
                plugin.getConfig().set("claims.map-navigation-limit",30);
                gui.openAdmin(player,other.id());
            });
            steps.click(51);
            steps.check(() -> check(holder().viewport().center().x()==101 && holder().restrictedLandId().equals(other.id()),"Remote admin selection retained"));
            steps.click(22);
            steps.check(() -> check(lands.claimCount(other.id())==2,"Admin adds chunk to selected land only"));
            steps.click(22);
            steps.check(() -> {
                check(top.getHolder() instanceof UnclaimConfirmationHolder,"Admin remote confirmation");
                try {
                    lands.adminUnclaim(disputed);
                    lands.create(UUID.randomUUID(),"Replacement Land",disputed);
                } catch (Exception exception) { throw new java.util.concurrent.CompletionException(exception); }
            });
            steps.click(11);
            steps.check(() -> {
                check(lands.landAt(disputed).orElseThrow().name().equals("Replacement Land"),"Stale confirmation cannot remove a different land");
                permission[0]=false;
            });
            steps.click(51);
            steps.check(() -> {
                check(holder().viewport().offsetX()==1,"Revoked admin permission cannot move");
                permission[0]=true;
                gui.openAdminClaims(player, zone.id());
                check(top.getItem(22).getType() == Material.PURPLE_STAINED_GLASS_PANE, "First Safe Zone uses purple");
                check(top.getItem(23).getType() == Material.BLUE_STAINED_GLASS_PANE, "Same-named neighboring Safe Zone uses blue");
            });
            steps.click(23);
            steps.check(() -> check(holder().restrictedLandId().equals(zone.id()), "Neighbor cannot be unclaimed through this zone"));
            steps.click(50,22);
            steps.check(() -> {
                check(lands.landAt(new ChunkPosition(first.worldId(),0,2)).orElseThrow().id().equals(zone.id()), "Safe Zone claims selected chunk");
                check(lands.landAt(neighborChunk).orElseThrow().id().equals(neighbor.id()), "Neighbor stays independent");
                check(holder().viewport().offsetZ()==1,"Safe Zone viewport retained");
            });
            if(Bukkit.getWorlds().size()>1) {
                steps.check(() -> {
                    gui.open(player);
                    location.setWorld(Bukkit.getWorlds().get(1));
                });
                steps.click(51);
                steps.check(() -> {
                    check(holder().viewport().offsetX()==0,"Player world change invalidates old map");
                    location.setWorld(Bukkit.getWorlds().getFirst());
                    gui.openAdminClaims(player, zone.id());
                });
            }
            steps.check(() -> plugin.getConfig().set("claims.disabled-worlds",List.of(location.getWorld().getName())));
            steps.click(51);
            steps.check(() -> check(holder().viewport().offsetX()==0,"Disabled world blocks movement"));
            steps.check(() -> {
                plugin.getConfig().set("claims.disabled-worlds", List.of());
                click(listener, bottom, 51);
                gui.open(player);
            });
            steps.tick();
            steps.check(() -> check(holder().viewport().offsetX()==0 && !holder().administrator(), "Queued click cannot change a newly opened menu"));
            steps.check(() -> {
                location.getWorld().getChunkAt(neighborChunk.x(), neighborChunk.z());
                new ClaimAdminGui(plugin, lands).openSafeZone(player, neighbor.id());
                check(teleportTarget.get() == null, "Opening a Safe Zone does not teleport");
                var adminListener = new ClaimAdminListener(plugin, lands, null);
                allowTeleport = true;
                click(adminListener::onClick, bottom, 11);
            });
            steps.tick(8);
            steps.check(() -> {
                var target = teleportTarget.get();
                check(target != null && target.getWorld().getUID().equals(neighborChunk.worldId())
                        && target.getBlockX() >> 4 == neighborChunk.x()
                        && target.getBlockZ() >> 4 == neighborChunk.z(), "Teleport goes to the selected Safe Zone");
            });
            if (Bukkit.getSpawnRadius() > 0) {
                var testWorld = location.getWorld();
                var spawn = testWorld.getSpawnLocation();
                int radius = Bukkit.getSpawnRadius();
                var protectedChunk = new ChunkPosition(testWorld.getUID(), (spawn.getBlockX() - radius) >> 4,
                        (spawn.getBlockZ() - radius) >> 4);
                var adminListener = new ClaimAdminListener(plugin, lands, null);
                steps.check(() -> {
                    if (lands.landAt(protectedChunk).isPresent()) {
                        throw new AssertionError("The spawn test requires a free corner chunk");
                    }
                    plugin.getConfig().set("integrations.vanilla-spawn-protection.enabled", true);
                    location = new Location(testWorld, protectedChunk.minBlockX() + 8, 80, protectedChunk.minBlockZ() + 8);
                    check(new VanillaSpawnProtectionIntegration().blocksClaim(protectedChunk), "Test chunk overlaps protected spawn");
                    permission[0] = false;
                    try {
                        command.createFromMenu(player, "Protected Spawn");
                        check(lastMessage.contains("Move farther from spawn"), "Creation explains how to leave spawn protection");
                        lastMessage = null;
                        command.claimFromMenu(player, protectedChunk);
                        check(lastMessage != null && lastMessage.contains("Move farther from spawn"),
                                "Expansion explains how to leave spawn protection");
                    } catch (Exception error) { throw new java.util.concurrent.CompletionException(error); }
                    check(lands.landAt(protectedChunk).isEmpty(), "A player claim cannot overlap spawn protection");
                    permission[0] = true;
                    new ClaimAdminGui(plugin, lands).openSafeZones(player);
                    click(adminListener::onClick, bottom, 49);
                });
                steps.tick();
                steps.check(() -> check(lands.landAt(protectedChunk).filter(lands::isAdministrative).isPresent(),
                        "A permitted administrator can create a Safe Zone inside spawn protection"));
            }
            return steps.result.thenApply(ignored -> checks).whenComplete((result, error) -> cleanup(storage, plugin, previous));
        } catch (Throwable error) {
            cleanup(storage, plugin, previous);
            throw error;
        }
    }
    private void cleanup(SqliteLandStorage storage, LandWardPlugin plugin, Map<String, Object> previous) {
        try {
            storage.close();
        } catch (Exception exception) {
            throw new java.util.concurrent.CompletionException(exception);
        } finally {
            previous.forEach((key,value)->plugin.getConfig().set(key,value));
            GuiLayout.forget(top);
        }
    }

    private final class Steps {
        private final LandWardPlugin plugin;
        private final LandMapListener listener;
        private final Inventory bottom;
        private CompletableFuture<Void> result = CompletableFuture.completedFuture(null);

        private Steps(LandWardPlugin plugin, LandMapListener listener, Inventory bottom) {
            this.plugin = plugin;
            this.listener = listener;
            this.bottom = bottom;
        }

        private void click(int... slots) {
            for (int slot : slots) {
                check(() -> ChunkMapServerProbe.this.click(listener, bottom, slot));
                tick();
            }
        }

        private void check(Runnable check) { result = result.thenRun(check); }
        private void tick() { tick(1); }
        private void tick(int delay) {
            result = result.thenCompose(ignored -> {
                var next = new CompletableFuture<Void>();
                plugin.scheduler().globalLater(() -> next.complete(null), delay);
                return next;
            });
        }
    }

    private LandMapHolder holder() { return (LandMapHolder)top.getHolder(); }
    private void click(LandMapListener listener, Inventory bottom, int slot) {
        click(listener::onClick, bottom, slot);
    }

    private void click(java.util.function.Consumer<InventoryClickEvent> listener, Inventory bottom, int slot) {
        Inventory current=top;
        int raw = -1;
        for (int index=0;index<current.getSize();index++) if (GuiLayout.action(current,index)==slot) { raw=index; break; }
        if (raw<0) throw new AssertionError("Missing action " + slot);
        var event=new InventoryClickEvent(view(current, bottom),InventoryType.SlotType.CONTAINER,raw,ClickType.LEFT,InventoryAction.PICKUP_ALL);
        listener.accept(event); check(event.isCancelled(),"Every click cancelled");
    }
    private InventoryView view(Inventory current, Inventory bottom) {
        return (InventoryView)Proxy.newProxyInstance(InventoryView.class.getClassLoader(),new Class<?>[]{InventoryView.class},(proxy,method,args)->switch(method.getName()) {
            case "getTopInventory" -> current; case "getBottomInventory" -> bottom; case "getPlayer" -> player;
            case "getType" -> InventoryType.CHEST; case "getInventory" -> (int)args[0]<current.getSize()?current:bottom;
            case "convertSlot" -> args[0]; case "getSlotType" -> InventoryType.SlotType.CONTAINER;
            case "getItem" -> current.getItem((int)args[0]); default -> null;
        });
    }
    private void check(boolean condition,String detail) { checks++; if(!condition) throw new AssertionError(detail); }
}
