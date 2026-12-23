using System.IO.Compression;
using System.Reflection;
using System.Text;
using System.Text.RegularExpressions;
using Xunit;

namespace Endatix.Events.Contracts.Tests;

public class NugetOrgPackageTests
{
    private static readonly string _repositoryRoot = typeof(NugetOrgPackageTests).Assembly
        .GetCustomAttributes<AssemblyMetadataAttribute>().Single(metadata => metadata.Key == "RepositoryRoot").Value!;

    [Fact]
    public void Package_ForNugetOrg_HoldsNothingPrivate()
    {
        // Arrange
        using var package = ZipFile.OpenRead(
            Path.Combine(_repositoryRoot, "build", "packages", "nuget", "Endatix.Events.Contracts.nupkg"));
        var privateText = new Regex(
            $@"api-contracts|github\.com|ghcr\.io|<repository|\b[0-9a-f]{{40}}\b|/home/|/Users/|[A-Z]:\\Users|{Regex.Escape(_repositoryRoot)}",
            RegexOptions.IgnoreCase);

        // Act
        var found = package.Entries.SelectMany(entry => Texts(entry)
            .SelectMany(text => privateText.Matches(text))
            .Select(match => $"{entry.FullName}: {match.Value}"));

        // Assert
        Assert.Contains(package.Entries, entry => entry.Name == "Endatix.Events.Contracts.dll");
        Assert.Empty(found);
    }

    // Assemblies store some strings as UTF-16, at even or odd offsets.
    private static string[] Texts(ZipArchiveEntry entry)
    {
        using var stream = entry.Open();
        using var buffer = new MemoryStream();
        stream.CopyTo(buffer);
        var bytes = buffer.ToArray();
        return
        [
            Encoding.Latin1.GetString(bytes),
            Encoding.Unicode.GetString(bytes),
            Encoding.Unicode.GetString(bytes, Math.Min(1, bytes.Length), Math.Max(0, bytes.Length - 1))
        ];
    }
}
