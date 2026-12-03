# See? Ice!

A Minecraft 1.20.1 mod for Forge and Fabric that makes icebergs 
[Valkyrien Skies 2](https://github.com/ValkyrienSkies/Valkyrien-Skies-2) ships.

## LLM Disclosure
<p>LLMs are used in the creation of this project, because I care far more about the project existing than I care about enjoying the process of writing code. This is not to disparage the efforts and talents and artwork that goes into programming, I simply choose to spend my time more on the design and art of this project than the programming of this project.
</p>
<p>
I will always work to ensure that, to the best of my ability, LLM usage is kept as ethical as possible. I do know how to write code and make mods, and there will always be eyes on any code that makes it to the end user's computer.
</p>
<p><b>There will never be any usage of any AI generated artwork or assets in this project.</b> In this house we only use real talented artists, and when possible, we pay them. The only job that the LLM will ever replace is my own.</p>

## Building

```
./gradlew build
```

The jars are `fabric/build/libs/seeice-fabric-<version>.jar` and `forge/build/libs/seeice-forge-<version>.jar`.

Valkyrien Skies is taken from `mavenLocal()` first, then from the Valkyrien Skies maven; the versions are
`vs2_version` and `vscore_version` in `gradle.properties`.
