using System;
using System.Linq;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace Endatix.Events.Contracts;

/// <summary>JSON settings for reading and writing event bodies.</summary>
public static class EventJson
{
    /// <summary>Read-only options that know every event body and fixed list in this package.</summary>
    public static JsonSerializerOptions Options { get; } = CreateOptions();

    private static JsonSerializerOptions CreateOptions()
    {
        var options = new JsonSerializerOptions();
        var converterTypes = typeof(EventJson).Assembly.GetExportedTypes()
            .Where(type => !type.IsAbstract && typeof(JsonConverter).IsAssignableFrom(type));
        foreach (var converterType in converterTypes)
        {
            options.Converters.Add((JsonConverter)Activator.CreateInstance(converterType)!);
        }

        // Without them, fixed lists would silently be written as numbers.
        if (options.Converters.Count == 0)
        {
            throw new InvalidOperationException(
                "No event converters found in Endatix.Events.Contracts. Exclude the assembly from trimming.");
        }

        options.MakeReadOnly(populateMissingResolver: true);
        return options;
    }
}
