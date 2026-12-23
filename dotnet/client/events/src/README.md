# Endatix.Events.Contracts

C# types for the `data` of the events Endatix sends through its message broker. Messages are
CloudEvents 1.0 JSON. The YAML schemas and an example of each message are in the package's
`specifications/` folder.

Check the CloudEvents `type` and the version at the end of `dataschema`, then read `data`. Register
the converters of the event and of each fixed list it uses:

```csharp
using System.Text.Json;
using Endatix.Events.Contracts.Model;

private static readonly JsonSerializerOptions EventJson = new()
{
    Converters = { new SubmissionUpdatedV1JsonConverter(), new SubmissionUpdatedV1ChangeJsonConverter() }
};

using var message = JsonDocument.Parse(json);
var submission = message.RootElement.GetProperty("data").Deserialize<SubmissionUpdatedV1>(EventJson)!;
```

Reading ignores unknown fields. It throws an `ArgumentException` or a `JsonException` when a required
field is missing, a field is null, or a value is not in its fixed list; handle both. It does not check
patterns, list lengths or repeated items.
