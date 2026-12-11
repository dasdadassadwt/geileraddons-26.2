package geiler.addons.client.module.impl;

import geiler.addons.client.dungeon.DungeonRoomTracker;
import net.minecraft.core.BlockPos;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import geiler.addons.client.utility.JavaStringSemantics;

/** Isolated no-server checks for room filtering, markers, miniboss identity, and capture boundaries. */
public final class DungeonMobEspAcceptanceChecks {
	private DungeonMobEspAcceptanceChecks() { }

	public static void main(String[] args) {
		run();
	}

	public static void run() {
		DungeonMobEspModuleKotlinChecks.run();
		MinibossProfileMatchPolicyChecks.run();
		checkConfirmedRoomFootprints();
		checkShadowAssassinIdentityAndRendering();
		checkDevonianMobClassificationAndPacketTracking();
		checkAppearanceIdentityParsing();
		checkEntityCaptureText();
		checkJavaStringSemantics();
		checkReviewedAppearanceMatching();
		checkLoadedEntityMemory();
	}

	private static void checkAppearanceIdentityParsing() {
		String url = "http://textures.minecraft.net/texture/0123456789abcdef0123456789abcdef";
		String firstValue = texturePropertyValue(100L, url, "slim");
		String renewedValue = texturePropertyValue(200L, url, "slim");
		var firstIdentity = MinibossAppearanceCapture.appearanceIdentityFromTexturePropertyValue(firstValue);
		var renewedIdentity = MinibossAppearanceCapture.appearanceIdentityFromTexturePropertyValue(renewedValue);
		String firstSignature = firstIdentity == null ? null : firstIdentity.textureSignature();
		String renewedSignature = renewedIdentity == null ? null : renewedIdentity.textureSignature();
		check(firstSignature != null && firstSignature.equals(renewedSignature)
			&& firstSignature.matches("sha256:[0-9a-f]{64}") && "slim".equals(firstIdentity.model()),
			"texture identity hashing stays stable across refreshed profile payloads and records a safe model variant");
		var classicIdentity = MinibossAppearanceCapture.appearanceIdentityFromTexturePropertyValue(
			texturePropertyValue(250L, url, null));
		var unknownModelIdentity = MinibossAppearanceCapture.appearanceIdentityFromTexturePropertyValue(
			texturePropertyValue(260L, url, "unrecognized-model"));
		check(classicIdentity != null && "classic".equals(classicIdentity.model())
			&& unknownModelIdentity != null && "unknown".equals(unknownModelIdentity.model()),
			"model metadata is normalized to classic, slim, or unknown without preserving arbitrary values");
		check(MinibossAppearanceCapture.skinSignatureFromTexturePropertyValue(
			texturePropertyValue(300L, "https://example.com/texture/0123456789abcdef0123456789abcdef", "slim")) == null,
			"appearance identity rejects non-Mojang texture URLs");
		check(MinibossAppearanceCapture.skinSignatureFromTexturePropertyValue("not-base64") == null,
			"malformed profile texture data fails closed");
		String deepJson = "{\"textures\":{\"SKIN\":{\"url\":\"" + url + "\"}},\"extra\":"
			+ "[".repeat(20) + "0" + "]".repeat(20) + "}";
		check(MinibossAppearanceCapture.skinSignatureFromTexturePropertyValue(encodeJson(deepJson)) == null,
			"deeply nested profile JSON is rejected before Gson tree parsing");
		String flatJson = "{\"textures\":{\"SKIN\":{\"url\":\"" + url + "\"}},\"extra\":["
			+ "0,".repeat(2_300) + "0]}";
		check(MinibossAppearanceCapture.skinSignatureFromTexturePropertyValue(encodeJson(flatJson)) == null,
			"flat profile arrays exceeding the token budget are rejected before Gson tree parsing");
	}

	private static void checkEntityCaptureText() {
		check(EntityCaptureText.field("name", "a\nb|c").equals("name=a b\\|c"),
			"capture fields flatten newlines and escape the field separator");
		check(EntityCaptureText.field("x", null).equals("x=-"), "a missing capture value prints as -");
		String longValue = EntityCaptureText.field("v", "z".repeat(500));
		check(longValue.length() == 2 + EntityCaptureText.MAX_VALUE_CHARS && longValue.endsWith("..."),
			"long capture values are cut to the bounded length");
		check(EntityCaptureText.insideSphere(3, 0, 4, 5) && !EntityCaptureText.insideSphere(3, 1, 4, 5),
			"the capture radius is a sphere around the look point, not a box");
		check(EntityCaptureText.line(java.util.List.of("a=1", "b=2")).equals("a=1 | b=2"),
			"capture fields join with a visible separator");
	}

	private static void checkJavaStringSemantics() {
		String emSpace = "\u2003";
		String nonBreakingSpace = "\u00a0";
		check((emSpace + "✯").equals(JavaStringSemantics.trim(emSpace + "✯"))
			&& !DungeonMobEspSupport.isStarred(emSpace + "✯")
			&& !DungeonStarredMobTracker.hasDevonianStarEvidence(emSpace + "✯"),
			"raw Java trim preserves non-ASCII whitespace while chat normalization still flattens it before star checks");
		check(nonBreakingSpace.equals(JavaStringSemantics.trim(" " + nonBreakingSpace + " "))
			&& !JavaStringSemantics.isBlank(nonBreakingSpace)
			&& JavaStringSemantics.isBlank(emSpace),
			"shared whitespace helpers match Java trim and isBlank boundaries");
	}

	private static String texturePropertyValue(long timestamp, String url, String model) {
		String metadata = model == null ? "" : ",\"metadata\":{\"model\":\"" + model + "\"}";
		String json = "{\"timestamp\":" + timestamp + ",\"signatureRequired\":true,\"textures\":{\"SKIN\":{\"url\":\""
			+ url + "\"" + metadata + "}}}";
		return encodeJson(json);
	}

	private static String encodeJson(String json) {
		return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
	}

	private static void checkReviewedAppearanceMatching() {
		String knownUrl = "https://textures.minecraft.net/texture/abcdef0123456789abcdef0123456789";
		var knownAppearance = MinibossAppearanceCapture.appearanceIdentityFromTexturePropertyValue(
			texturePropertyValue(400L, knownUrl, "classic"));
		var unknownAppearance = MinibossAppearanceCapture.appearanceIdentityFromTexturePropertyValue(
			texturePropertyValue(401L,
				"https://textures.minecraft.net/texture/1234567890abcdef1234567890abcdef", "classic"));
		check(knownAppearance != null && unknownAppearance != null,
			"catalog matching fixtures use validated Minecraft texture identities");
		String entry = catalogEntry(knownAppearance.textureSignature(), knownAppearance.model(),
			"Frozen Adventurer", true, "local capture review", "logs/session/Dungeon_Mob_ESP.log#12",
			"user-local", "crosshair-confirmed Frozen Adventurer in an F7 run");
		MinibossAppearanceCatalog.ParseResult parsed = MinibossAppearanceCatalog.parse(catalogJson(entry));
		check(parsed.valid() && parsed.entryCount() == 1 && parsed.unreviewedCount() == 0
			&& "Frozen Adventurer".equals(parsed.catalog().labelFor(knownAppearance)),
			"a complete human-reviewed signature record enables early matching for its exact skin model");
		check(parsed.catalog().labelFor(unknownAppearance) == null,
			"an unknown texture signature remains unmatched");

		MinibossAppearanceCatalog profileConflict = MinibossAppearanceCatalog.parse(catalogJson(
			catalogEntry(knownAppearance.textureSignature(), knownAppearance.model(), "Frozen Adventurer", true,
				"local capture review", "session-log#13", "user-local", "reviewed visual identity"))).catalog();
		UUID profileId = UUID.randomUUID();
		DungeonMinibossProfileTracker exactNameWins = new DungeonMinibossProfileTracker();
		var matchingIdentity = MinibossProfileMatchPolicy.IdentitySnapshot.of(profileId, "Diamond Guy",
			Set.of(profileId), Set.of("Diamond Guy"));
		exactNameWins.onPlayerInfo(profileId, "Diamond Guy", knownAppearance, profileConflict, matchingIdentity);
		exactNameWins.onPlayerSpawn(profileId, 88, true);
		check("Diamond Guy".equals(exactNameWins.minibossLabel(88))
			&& "Diamond Guy".equals(exactNameWins.profileName(88)),
			"an exact recognized player-profile name takes precedence over a conflicting reviewed skin mapping");

		UUID mappedProfile = UUID.randomUUID();
		DungeonMinibossProfileTracker signatureTracker = new DungeonMinibossProfileTracker();
		signatureTracker.onPlayerInfo(mappedProfile, "NPC-4821", knownAppearance, parsed.catalog(),
			MinibossProfileMatchPolicy.IdentitySnapshot.empty());
		signatureTracker.onPlayerSpawn(mappedProfile, 89, true);
		check("Frozen Adventurer".equals(signatureTracker.minibossLabel(89))
			&& "NPC-4821".equals(signatureTracker.profileName(89))
			&& signatureTracker.packetDiagnostics().contains("reviewedAppearanceProfiles=1"),
			"a reviewed skin mapping provides the label for an unnamed NPC profile");

		UUID partyProfile = UUID.randomUUID();
		var currentParty = MinibossProfileMatchPolicy.IdentitySnapshot.of(UUID.randomUUID(), "LocalPlayer",
			Set.of(partyProfile), Set.of("PartyMate"));
		DungeonMinibossProfileTracker partyExcluded = new DungeonMinibossProfileTracker();
		partyExcluded.onPlayerInfo(partyProfile, "NPC-PARTY", knownAppearance, parsed.catalog(), currentParty);
		partyExcluded.onPlayerSpawn(partyProfile, 91, true);
		check(!partyExcluded.isTrackedEntity(91)
			&& partyExcluded.packetDiagnostics().contains("appearanceIdentityExclusions=1"),
			"a catalog skin match is rejected when its UUID belongs to the current party identity snapshot");
		DungeonMinibossProfileTracker partyNameExcluded = new DungeonMinibossProfileTracker();
		UUID otherPartyProfile = UUID.randomUUID();
		partyNameExcluded.onPlayerInfo(otherPartyProfile, "PartyMate", knownAppearance, parsed.catalog(), currentParty);
		partyNameExcluded.onPlayerSpawn(otherPartyProfile, 93, true);
		check(!partyNameExcluded.isTrackedEntity(93),
			"a catalog skin match is rejected when its profile name belongs to the current party identity snapshot");
		DungeonMinibossProfileTracker localExcluded = new DungeonMinibossProfileTracker();
		UUID localProfile = currentParty.localPlayerId();
		localExcluded.onPlayerInfo(localProfile, "NPC-LOCAL", knownAppearance, parsed.catalog(), currentParty);
		localExcluded.onPlayerSpawn(localProfile, 92, true);
		check(!localExcluded.isTrackedEntity(92),
			"a catalog skin match is rejected when its UUID belongs to the local player");

		MinibossAppearanceCatalog.ParseResult unreviewed = MinibossAppearanceCatalog.parse(catalogJson(
			catalogEntry(knownAppearance.textureSignature(), knownAppearance.model(), "Frozen Adventurer", false,
				"pending review", "session-log#14", "user-local", "not yet confirmed")));
		check(unreviewed.valid() && unreviewed.unreviewedCount() == 1
			&& unreviewed.catalog().labelFor(knownAppearance) == null,
			"unreviewed records remain in the file for review but cannot drive entity matching");

		String duplicate = catalogEntry(knownAppearance.textureSignature(), knownAppearance.model(),
			"Frozen Adventurer", true, "source", "ref#1", "user-local", "evidence") + ","
			+ catalogEntry(knownAppearance.textureSignature(), knownAppearance.model(),
				"Frozen Adventurer", true, "source", "ref#2", "user-local", "evidence");
		check(!MinibossAppearanceCatalog.parse(catalogJson(duplicate)).valid(),
			"duplicate signature/model mappings invalidate the whole catalog instead of choosing a row silently");
		String invalidSignature = catalogEntry("sha256:" + "z".repeat(64), "classic", "Frozen Adventurer",
			true, "source", "ref", "user-local", "evidence");
		String invalidLabel = catalogEntry(knownAppearance.textureSignature(), "classic", "Fel", true,
			"source", "ref", "user-local", "evidence");
		check(!MinibossAppearanceCatalog.parse(catalogJson(invalidSignature)).valid()
			&& !MinibossAppearanceCatalog.parse(catalogJson(invalidLabel)).valid(),
			"malformed hashes and labels outside the focused miniboss roster fail closed");
		String duplicateField = catalogJson(entry).replace("\"reviewed\":true", "\"reviewed\":true,\"reviewed\":false");
		check(!MinibossAppearanceCatalog.parse(duplicateField).valid(),
			"duplicate JSON object fields are rejected instead of using last-field-wins behavior");
		check(!MinibossAppearanceCatalog.parse(" ".repeat(MinibossAppearanceCatalog.MAX_BYTES + 1)).valid(),
			"catalog input is bounded before parsing");
	}

	private static String catalogJson(String profiles) {
		return "{\"schema\":\"" + MinibossAppearanceCatalog.SCHEMA + "\",\"version\":"
			+ MinibossAppearanceCatalog.VERSION + ",\"profiles\":[" + profiles + "]}";
	}

	private static String catalogEntry(String signature, String model, String label, boolean reviewed,
		String source, String sourceReference, String license, String evidence) {
		return "{\"signature\":\"" + signature + "\",\"skinModel\":\"" + model
			+ "\",\"label\":\"" + label + "\",\"reviewed\":" + reviewed
			+ ",\"source\":\"" + source + "\",\"sourceReference\":\"" + sourceReference
			+ "\",\"license\":\"" + license + "\",\"evidence\":\"" + evidence + "\"}";
	}

	private static void checkConfirmedRoomFootprints() {
		var cell = new DungeonRoomTracker.CellKey(2, 3);
		var footprint = DungeonRoomTracker.MapRoomFootprint.of(null, List.of(cell));
		check(footprint.cells().equals(List.of(cell))
			&& "cells:2,3".equals(footprint.footprintKey()),
			"calibrated geometry keeps the confirmed physical cells in a geometry-derived key");
		int roomX = geiler.addons.client.dungeon.DungeonGridRules.GRID_MIN
			+ cell.x() * geiler.addons.client.dungeon.DungeonGridRules.CELL_STRIDE;
		int roomZ = geiler.addons.client.dungeon.DungeonGridRules.GRID_MIN
			+ cell.z() * geiler.addons.client.dungeon.DungeonGridRules.CELL_STRIDE;
		check(DungeonMobEspSupport.isAllowedByRoomFilter(true, footprint,
			new BlockPos(roomX + 8, 70, roomZ + 8)), "a target in the local physical room passes the strict room filter");
		check(!DungeonMobEspSupport.isAllowedByRoomFilter(true, footprint,
			new BlockPos(roomX + geiler.addons.client.dungeon.DungeonGridRules.CELL_STRIDE + 8, 70, roomZ + 8)),
			"a target in the adjacent physical cell is excluded when targets are limited to this room");
	}

	private static void checkShadowAssassinIdentityAndRendering() {
		check("Frozen Adventurer".equals(DungeonMobEspSupport.recognizedMinibossLabel(
			"✯ [Lv 100] Frozen Adventurer 12,000/12,000❤"))
			&& "Diamond Guy".equals(DungeonMobEspSupport.recognizedMinibossLabel("Healthy Diamond Guy"))
			&& "King Midas".equals(DungeonMobEspSupport.recognizedMinibossLabel(
				"✯ [Lv 100] King Midas 12,000/12,000❤"))
			&& DungeonMobEspSupport.recognizedMinibossLabel("Unrecognized Dungeon Mob") == null,
			"automatic capture canonicalizes King Midas and other recognized miniboss nameplates while rejecting unknown labels");
		check(DungeonMobEspSupport.isShadowAssassinProfileName("Shadow Assassin"),
			"the verified profile name identifies the hidden Shadow Assassin body");
		check(DungeonMobEspSupport.isExactDungeonMinibossProfileName("Lost Adventurer")
			&& DungeonMobEspSupport.isExactDungeonMinibossProfileName("Diamond Guy")
			&& DungeonMobEspSupport.isExactDungeonMinibossProfileName("King Midas"),
			"the other reference-verified exact player profiles belong to the existing miniboss roster");
		check(!DungeonMobEspSupport.isExactDungeonMinibossProfileName("Frozen Adventurer")
			&& !DungeonMobEspSupport.isExactDungeonMinibossProfileName("Angry Archaeologist")
			&& !DungeonMobEspSupport.isExactDungeonMinibossProfileName("shadow assassin"),
			"profile-only recovery remains exact and excludes label-only targets and case variants");
		check(!DungeonMobEspSupport.isShadowAssassinProfileName("shadow assassin"),
			"a similarly named player profile does not match the exact NPC name");
		check("associated".equals(DungeonMobEspSupport.shadowAssassinAssociationReason(
			"✯ Shadow Assassin 100,000❤", 42, 41, true, false, 9_000_000.0)),
			"the named armor stand resolves to its adjacent living body without a distance cutoff");
		check(!"associated".equals(DungeonMobEspSupport.shadowAssassinAssociationReason(
			"Lost Adventurer", 42, 41, true, false, 1.0)),
			"another miniboss name cannot claim the Shadow Assassin body association");

		UUID profile = UUID.randomUUID();
		DungeonMinibossProfileTracker tracker = new DungeonMinibossProfileTracker();
		tracker.onPlayerInfo(profile, "Shadow Assassin");
		tracker.onPlayerSpawn(profile, 71, true);
		check(tracker.isTrackedEntity(71) && "Shadow Assassin".equals(tracker.profileName(71)),
			"player info followed by spawn associates the exact profile and NPC");
		tracker.clear();
		tracker.onPlayerSpawn(profile, 72, true);
		tracker.onPlayerInfo(profile, "Lost Adventurer");
		check(tracker.isTrackedEntity(72) && "Lost Adventurer".equals(tracker.profileName(72)),
			"spawn followed by player info associates another exact miniboss profile");
		tracker.onEntityRemoved(72);
		check(!tracker.isTrackedEntity(72), "entity removal clears the packet association");

		double previousX = 0, previousY = 70, previousZ = 0;
		double currentX = 4, currentY = 72, currentZ = -2;
		float partialTick = 0.5f;
		var interpolatedBounds = DungeonMobEspSupport.fullShadowAssassinBounds(
			previousX, previousY, previousZ, currentX, currentY, currentZ, partialTick);
		check(Math.abs(interpolatedBounds.getCenter().x - 2.0) < 0.0001
			&& Math.abs(interpolatedBounds.minY - 71.0) < 0.0001
			&& Math.abs(interpolatedBounds.getCenter().z + 1.0) < 0.0001,
			"the expanded Shadow Assassin body box uses the supplied interpolated scalar position");
	}

	private static void checkDevonianMobClassificationAndPacketTracking() {
		check(DungeonStarredMobTracker.classifyStarredNameplate("[Lv 100] ✯ Shadow Assassin 80,000❤")
			== DungeonStarredMobTracker.MobClass.SHADOW_ASSASSIN
			&& DungeonStarredMobTracker.classifyStarredNameplate("[Lv 100] ✯ Fels 80,000❤")
			== DungeonStarredMobTracker.MobClass.FEL
			&& DungeonStarredMobTracker.classifyStarredNameplate("[Lv 100] ✯ Skeleton Master 80,000❤")
			== DungeonStarredMobTracker.MobClass.SKELETON_MASTER,
			"Devonian's Shadow Assassin, Fel, and Skeleton Master nameplate classes are recognized");
		var fel = DungeonStarredMobTracker.classifyStarredNameplate("[Lv 100] ✯ Speedy Fels 1.5M❤");
		check(fel == DungeonStarredMobTracker.MobClass.FEL
			&& DungeonStarredMobTracker.bodyEntityId(742967, fel) == 742966
			&& DungeonStarredMobTracker.classifyStarredNameplate("Healthy Fels 4.7M❤") == null,
			"a captured starred Fel nameplate points at the enderman one id below; unstarred Fels are not tracked");
		check(fel.acceptsBody(true) && !fel.acceptsBody(false)
			&& DungeonStarredMobTracker.MobClass.SKELETON_MASTER.acceptsBody(false),
			"Fel nameplates only latch onto an enderman body; other classes keep any body");
		check(DungeonStarredMobTracker.classifyStarredNameplate("[Lv 100] ✯ Withermancer 80,000❤")
			== DungeonStarredMobTracker.MobClass.WITHERMANCER
			&& DungeonStarredMobTracker.classifyStarredNameplate("[Lv 100] ✯ Zombie Lord 80,000❤")
			== DungeonStarredMobTracker.MobClass.LORD
			&& DungeonStarredMobTracker.classifyStarredNameplate("[Lv 100] ✯ Zombie Commander 80,000❤")
			== DungeonStarredMobTracker.MobClass.ZOMBIE_COMMANDER
			&& DungeonStarredMobTracker.classifyStarredNameplate("[Lv 100] ✯ Super Archer 80,000❤")
			== DungeonStarredMobTracker.MobClass.SUPER_ARCHER,
			"Withermancer, Lord, Zombie Commander, and Super Archer classes match Devonian labels");
		check(DungeonStarredMobTracker.classifyStarredNameplate("[Lv 100] ✯ Lost Adventurer 80,000❤")
			== DungeonStarredMobTracker.MobClass.ADVENTURER
			&& DungeonStarredMobTracker.classifyStarredNameplate("[Lv 100] ✯ Angry Archaeologist 80,000❤")
			== DungeonStarredMobTracker.MobClass.ANGRY_ARCHAEOLOGIST
			&& DungeonStarredMobTracker.classifyStarredNameplate("[Lv 100] ✯ King Midas 80,000❤")
			== DungeonStarredMobTracker.MobClass.KING_MIDAS
			&& DungeonStarredMobTracker.classifyStarredNameplate("[Lv 100] ✯ Crypt Dreadlord 80,000❤")
			== DungeonStarredMobTracker.MobClass.STARRED_MOB,
			"Adventurer, Angry Archaeologist, King Midas, and generic fallback classes are recognized");
		check(DungeonStarredMobTracker.classifyStarredNameplate("Shadow Assassin") == null
			&& DungeonStarredMobTracker.classifyStarredNameplate("✯ Shadow Assassin") == null
			&& DungeonStarredMobTracker.classifyStarredNameplate("[Lv 100] ✯ Shadow Assassin")
			== DungeonStarredMobTracker.MobClass.SHADOW_ASSASSIN,
			"nameplate classification requires the star at an index of at least one");
		check(DungeonStarredMobTracker.bodyEntityId(42, DungeonStarredMobTracker.MobClass.SHADOW_ASSASSIN) == 41
			&& DungeonStarredMobTracker.bodyEntityId(42, DungeonStarredMobTracker.MobClass.WITHERMANCER) == 39,
			"the normal and Withermancer body offsets are minus one and minus three");
		check(DungeonMobEspSupport.isExactDungeonMinibossProfileName("Shadow Assassin")
			&& DungeonMobEspSupport.isExactDungeonMinibossProfileName("Lost Adventurer")
			&& DungeonMobEspSupport.isExactDungeonMinibossProfileName("Diamond Guy")
			&& DungeonMobEspSupport.isExactDungeonMinibossProfileName("King Midas")
			&& !DungeonMobEspSupport.isExactDungeonMinibossProfileName("Frozen Adventurer"),
			"only Devonian's four exact player profile names create profile-based miniboss targets");
		check(DungeonMobEspSupport.shouldAcceptMinibossProfile(false, false, false)
			&& !DungeonMobEspSupport.shouldAcceptMinibossProfile(true, false, false)
			&& DungeonMobEspSupport.shouldAcceptMinibossProfile(true, true, false)
			&& DungeonMobEspSupport.shouldAcceptMinibossProfile(true, false, true),
			"Only Starred filters ordinary profiles while Shadow Assassin identity remains independent of stars");
		check(!DungeonMobEspSupport.isOutsideRememberedHudRange(DungeonMobTargetMemory.Group.STARRED,
			1_000_000_000.0, 8)
			&& !DungeonMobEspSupport.isOutsideRememberedHudRange(DungeonMobTargetMemory.Group.MINIBOSS,
				1_000_000_000.0, 8)
			&& DungeonMobEspSupport.isOutsideRememberedHudRange(null, 1_000_000_000.0, 8),
			"retained Starred and Miniboss HUD targets bypass range while an unknown group remains range-limited");

		Object firstWorld = new Object();
		DungeonStarredMobTracker tracker = new DungeonStarredMobTracker();
		tracker.onWorld(firstWorld);
		tracker.onArmorStandSpawn(firstWorld, 42);
		tracker.onNameplateMetadata(firstWorld, 42, "[Lv 100] ✯ Shadow Assassin");
		check(tracker.resolveLoadedBodies(entityId -> false).isEmpty(),
			"a nameplate remains pending while its associated body has not arrived");
		var profileFirst = tracker.resolveLoadedBodies(entityId -> entityId == 41);
		check(profileFirst.size() == 1 && profileFirst.getFirst().bodyId() == 41
			&& profileFirst.getFirst().mobClass() == DungeonStarredMobTracker.MobClass.SHADOW_ASSASSIN,
			"the body can load after its starred nameplate and resolve without a range parameter");
		check(profileFirst.getFirst().source() == DungeonStarredMobTracker.ResolutionSource.ENTITY_ID_OFFSET,
			"the Devonian entity-ID offset remains the primary association path");

		DungeonStarredMobTracker spatialTracker = new DungeonStarredMobTracker();
		spatialTracker.onNameplateMetadata(firstWorld, 62, "[Lv 100] ✯ Skeleton Master");
		var spatialMatches = spatialTracker.resolveLoadedBodies(entityId -> entityId == 700,
			entityId -> entityId == 62 ? new DungeonStarredMobTracker.LabelPosition(10, 72.4, 10) : null,
			List.of(new DungeonStarredMobTracker.BodyCandidate(700, 10, 70, 10)));
		check(spatialMatches.size() == 1 && spatialMatches.getFirst().bodyId() == 700
			&& spatialMatches.getFirst().source() == DungeonStarredMobTracker.ResolutionSource.SPATIAL_FALLBACK,
			"when the ID offset is unavailable, one loaded body directly below the label resolves spatially");
		var ambiguousSpatial = DungeonStarredMobTracker.resolveSpatialBodyId(
			new DungeonStarredMobTracker.LabelPosition(10, 72.4, 10), List.of(
				new DungeonStarredMobTracker.BodyCandidate(700, 10, 70, 10),
				new DungeonStarredMobTracker.BodyCandidate(701, 10.2, 70, 10)));
		check(ambiguousSpatial.bodyId() < 0 && ambiguousSpatial.ambiguous(),
			"overlapping bodies below one label are rejected rather than highlighting the wrong mob");
		check(DungeonStarredMobTracker.resolveSpatialBodyId(new DungeonStarredMobTracker.LabelPosition(0, 70, 0),
			List.of(new DungeonStarredMobTracker.BodyCandidate(702, 0, 71, 0))).bodyId() < 0,
			"spatial fallback never associates a body above its nameplate");

		tracker.onNameplateMetadata(firstWorld, 52, "[Lv 100] ✯ Withermancer");
		tracker.onArmorStandSpawn(firstWorld, 52);
		var nameFirst = tracker.resolveLoadedBodies(entityId -> entityId == 49);
		check(nameFirst.size() == 1 && nameFirst.getFirst().bodyId() == 49
			&& nameFirst.getFirst().mobClass() == DungeonStarredMobTracker.MobClass.WITHERMANCER,
			"a nameplate metadata event arriving before the spawn callback keeps the minus-three association");

		tracker.onArmorStandSpawn(firstWorld, 44);
		tracker.onNameplateMetadata(firstWorld, 44, "[Lv 100] ✯ Withermancer");
		check(tracker.resolveLoadedBodies(entityId -> entityId == 41).size() == 1,
			"duplicate labels resolving to the same body are deduplicated");
		tracker.onEntityRemoved(41);
		check(tracker.resolveLoadedBodies(entityId -> entityId == 41).isEmpty(),
			"removing an associated body clears all labels pointing at it");
		tracker.onEntityRemoved(42);
		check(tracker.trackedNameplates() == 1,
			"removing a nameplate clears its association without clearing unrelated labels");
		check(tracker.onEntityRemoved(52).isEmpty() && tracker.trackedNameplates() == 0,
			"removing a nameplate clears only the stand entry without evicting its living mob body");
		tracker.onWorld(new Object());
		check(tracker.trackedNameplates() == 0 && tracker.resolveLoadedBodies(entityId -> true).isEmpty(),
			"a world change clears packet associations and queued targets");
		check(!DungeonMinibossProfileTracker.isOutsideConfiguredRange(
			MinibossProfileMatchPolicy.MatchSource.EXACT_PROFILE_NAME, 1_000_000_000.0, 8)
			&& DungeonMinibossProfileTracker.isOutsideConfiguredRange(
				MinibossProfileMatchPolicy.MatchSource.REVIEWED_APPEARANCE, 1_000_000_000.0, 8),
			"exact miniboss profiles have no mod-side range cutoff while reviewed appearance scans keep theirs");

		String[] exactProfiles = {"Shadow Assassin", "Lost Adventurer", "Diamond Guy", "King Midas"};
		DungeonMinibossProfileTracker batchedTracker = new DungeonMinibossProfileTracker();
		batchedTracker.onPlayerInfoUpdate(true, exactProfiles.length);
		for (int index = 0; index < exactProfiles.length; index++) {
			UUID profileId = UUID.randomUUID();
			batchedTracker.onPlayerInfo(profileId, exactProfiles[index]);
			batchedTracker.onPlayerSpawn(profileId, 80 + index, true);
		}
		check(batchedTracker.trackedCount() == exactProfiles.length
			&& batchedTracker.packetDiagnostics().contains("entries=4/add=4"),
			"batched player-info entries associate all four exact profile names without dropping later entries");
	}

	private static void checkLoadedEntityMemory() {
		check(DungeonMobTargetMemory.isPersistent(DungeonMobTargetMemory.Group.STARRED)
			&& DungeonMobTargetMemory.isPersistent(DungeonMobTargetMemory.Group.MINIBOSS)
			&& !DungeonMobTargetMemory.isPersistent(null),
			"only starred/miniboss snapshots persist across unloads; transient and missing groups do not");
		UUID normalizedId = UUID.randomUUID();
		var validBounds = new DungeonMobTargetMemory.Bounds(1, 2, 3, 4, 5, 6);
		var normalized = DungeonMobTargetMemory.Target.of(normalizedId, 7,
			DungeonMobTargetMemory.Group.MINIBOSS, null, null, validBounds, "F7:room", 10);
		var explicitDefaults = DungeonMobTargetMemory.Target.of(normalizedId, 7,
			DungeonMobTargetMemory.Group.MINIBOSS, "unknown", "", validBounds, "F7:room", 10, false);
		check(normalized.type().equals("unknown") && normalized.label().isEmpty()
			&& !normalized.fullShadowAssassin() && normalized.equals(explicitDefaults),
			"target snapshots normalize nullable labels and preserve record-style value equality");
		boolean invalidBoundsRejected = false;
		try {
			new DungeonMobTargetMemory.Bounds(Double.NaN, 0, 0, 1, 1, 1);
		} catch (IllegalArgumentException expected) {
			invalidBoundsRejected = true;
		}
		check(invalidBoundsRejected, "target bounds reject non-finite coordinates");

		DungeonMobTargetMemory memory = new DungeonMobTargetMemory();
		var first = target(UUID.randomUUID(), "F7:source-room", 100);
		memory.update(List.of(first), 100,
			ignored -> DungeonMobTargetMemory.Presence.LOADED_ALIVE, ignored -> first);
		long laterTick = 100 + 10_000_000L;
		var refreshed = target(first.uuid(), "F7:source-room", laterTick);
		check(memory.update(List.of(), laterTick,
			ignored -> DungeonMobTargetMemory.Presence.LOADED_ALIVE, ignored -> refreshed).equals(List.of(refreshed)),
			"a living loaded UUID remains highlighted through a very long gap with refreshed bounds");
		check(refreshed.fullShadowAssassin(),
			"memory refresh preserves the reference-confirmed Shadow Assassin render identity");
		check(memory.update(List.of(), laterTick + 1,
			ignored -> DungeonMobTargetMemory.Presence.UNLOADED, ignored -> null).equals(List.of(refreshed))
			&& memory.size() == 1,
			"a starred/miniboss UUID remains in memory during chunk unload with its last known position");
		memory.removeEntityId(first.entityId());
		check(memory.update(List.of(), laterTick + 2,
			ignored -> DungeonMobTargetMemory.Presence.UNLOADED, ignored -> null).isEmpty()
			&& memory.size() == 0,
			"an authoritative entity removal packet clears its remembered UUID immediately");

		var next = target(UUID.randomUUID(), "F7:source-room", laterTick + 2);
		memory.update(List.of(next), laterTick + 2,
			ignored -> DungeonMobTargetMemory.Presence.LOADED_ALIVE, ignored -> next);
		var movedRoom = target(next.uuid(), "F7:other-room", laterTick + 3);
		check(memory.update(List.of(), laterTick + 3,
			ignored -> DungeonMobTargetMemory.Presence.LOADED_ALIVE, ignored -> movedRoom).equals(List.of(movedRoom))
			&& memory.size() == 1,
			"room transitions keep a living UUID and refresh its current room association");
		check(memory.update(List.of(), laterTick + 4,
			ignored -> DungeonMobTargetMemory.Presence.LOADED_GONE, ignored -> null).isEmpty()
			&& memory.size() == 0,
			"a loaded dead or removed entity is cleared from memory");
		memory.update(List.of(next), laterTick + 5,
			ignored -> DungeonMobTargetMemory.Presence.LOADED_ALIVE, ignored -> next);
		memory.clear();
		check(memory.size() == 0,
			"dungeon reset clears persistent UUID memory");

		List<DungeonMobTargetMemory.Target> overLimit = new ArrayList<>();
		for (int index = 0; index <= DungeonMobTargetMemory.MAX_TARGETS; index++) {
			overLimit.add(target(UUID.randomUUID(), "F7:bounded-room", laterTick + 6,
				DungeonMobTargetMemory.Group.MINIBOSS));
		}
		memory.update(overLimit, laterTick + 6,
			ignored -> DungeonMobTargetMemory.Presence.LOADED_ALIVE, ignored -> null);
		List<DungeonMobTargetMemory.Target> retainedAtLimit = memory.update(List.of(), laterTick + 7,
			ignored -> DungeonMobTargetMemory.Presence.UNLOADED, ignored -> null);
		check(memory.size() == DungeonMobTargetMemory.MAX_TARGETS
			&& retainedAtLimit.size() == DungeonMobTargetMemory.MAX_TARGETS
			&& retainedAtLimit.stream().noneMatch(remembered -> remembered.uuid().equals(overLimit.getFirst().uuid())),
			"the 512-entry bound evicts the oldest UUID while retaining the newest persistent targets");

		memory.clear();
		var starred = target(UUID.randomUUID(), "F7:starred-room", laterTick + 8,
			DungeonMobTargetMemory.Group.STARRED);
		memory.update(List.of(starred), laterTick + 8,
			ignored -> DungeonMobTargetMemory.Presence.LOADED_ALIVE, ignored -> starred);
		check(memory.update(List.of(), laterTick + 9,
			ignored -> DungeonMobTargetMemory.Presence.UNLOADED, ignored -> null).equals(List.of(starred)),
			"starred UUIDs remain remembered across chunk unloads like miniboss UUIDs");
	}

	private static DungeonMobTargetMemory.Target target(UUID uuid, String roomKey, long tick) {
		return target(uuid, roomKey, tick, DungeonMobTargetMemory.Group.MINIBOSS);
	}

	private static DungeonMobTargetMemory.Target target(UUID uuid, String roomKey, long tick,
		DungeonMobTargetMemory.Group group) {
		boolean miniboss = group == DungeonMobTargetMemory.Group.MINIBOSS;
		String type = group == DungeonMobTargetMemory.Group.STARRED ? "minecraft:skeleton"
			: miniboss ? "minecraft:player" : "minecraft:armor_stand";
		String label = switch (group) {
			case STARRED -> "Crypt Dreadlord";
			case MINIBOSS -> "Shadow Assassin";
		};
		return DungeonMobTargetMemory.Target.of(uuid, 7, group, type, label,
			new DungeonMobTargetMemory.Bounds(1, 2, 3, 2, 4, 5), roomKey, tick, miniboss);
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new IllegalStateException(message);
	}
}
