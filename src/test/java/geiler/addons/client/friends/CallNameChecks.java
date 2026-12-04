package geiler.addons.client.friends;

import com.google.gson.JsonParser;
import java.util.List;

/** /call autofill: contact names from the NEU repo's abiphone constants and the argument slot (pure). */
public final class CallNameChecks {
	private CallNameChecks() { }

	public static void run() {
		var names = CallNameRules.parse(JsonParser.parseString(
			"{\"Maddox the Slayer\":{\"callNames\":[\"maddox\"]},\"St. Jerry\":{},\"Empty\":{\"callNames\":[]},\"Bad\":3}")
			.getAsJsonObject());
		check(names.equals(List.of("maddox", "stjerry")), "call names win; otherwise the contact name without spaces and dots: " + names);
		check("ma".equals(CallNameRules.partial("/call ma")) && "".equals(CallNameRules.partial("/CALL ")), "the first argument of /call is a contact");
		check(CallNameRules.partial("/call maddox x") == null && CallNameRules.partial("/call") == null
			&& CallNameRules.partial("/msg ma") == null && CallNameRules.partial("call ma") == null, "nothing else is a contact slot");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
