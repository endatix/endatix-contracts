# Endatix.Contracts

Contracts for integrating with Endatix. `Endatix.Contracts.Events` holds C# types for the `data` of the events Endatix sends through its message broker. Messages are
CloudEvents 1.0 JSON. The YAML schemas and an example of each message are in the package's
`specifications/` folder.

Check the CloudEvents `type`, and the version at the end of `dataschema`. `dataschema` only identifies
the schema; the file is not served at that address yet. Then read `data` with
`EventJson.Options`:

```csharp
using System.Text.Json;
using Endatix.Contracts.Events;

static SubmissionUpdatedV1 ReadData(string json)
{
    using var message = JsonDocument.Parse(json);
    return message.RootElement.GetProperty("data").Deserialize<SubmissionUpdatedV1>(EventJson.Options)
        ?? throw new JsonException("The message has no data.");
}
```

Reading ignores unknown fields. It throws an `ArgumentException` or a `JsonException` when a required
field is missing, a field is null, or a value is not in its fixed list; handle both.

The types do not check:

- an empty list, such as `changes` without a value
- a value repeated in a list
- the pattern of an id
