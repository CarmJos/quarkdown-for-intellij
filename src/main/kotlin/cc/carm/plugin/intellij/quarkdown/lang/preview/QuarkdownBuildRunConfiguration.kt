package cc.carm.plugin.intellij.quarkdown.lang.preview

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.LocatableConfigurationBase
import com.intellij.execution.configurations.LocatableRunConfigurationOptions
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessHandlerFactory
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project

/** The same configuration powers one-click PDF builds and persistent user profiles. */
class QuarkdownBuildRunConfiguration(
    project: Project,
    factory: ConfigurationFactory,
    name: String,
) : LocatableConfigurationBase<QuarkdownBuildRunConfiguration.BuildOptions>(project, factory, name) {
    class BuildOptions : LocatableRunConfigurationOptions() {
        var sourcePath by string()
        var exportPdf by property(true)
        var outputPath by string()
        var useProjectArguments by property(true)
        var additionalArguments by string()
    }

    override fun getOptions(): BuildOptions = super.getOptions() as BuildOptions

    internal var profile: BuildProfile
        get() = with(options) {
            BuildProfile(sourcePath.orEmpty(), exportPdf, outputPath.orEmpty(), useProjectArguments,
                additionalArguments.orEmpty())
        }
        set(value) {
            with(options) {
                sourcePath = value.source
                exportPdf = value.pdf
                outputPath = value.output
                useProjectArguments = value.inheritArguments
                additionalArguments = value.arguments
            }
        }

    override fun checkConfiguration() {
        profile.validation(project)?.let { throw RuntimeConfigurationError(it) }
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState {
        if (!TrustedProjects.isProjectTrusted(project)) throw ExecutionException(message("qd.build.trust"))
        val selected = profile
        selected.validation(project)?.let { throw ExecutionException(it) }
        val launcher = QuarkdownCli.resolveExecutable(project)
            ?: throw ExecutionException(message("quarkdown.preview.cli.not.found"))
        val command = GeneralCommandLine(selected.command(project, launcher))
        project.basePath?.let { command.setWorkDirectory(it) }
        val main = selected.sourceFile(project).invariantSeparatorsPath
        return object : CommandLineState(environment) {
            init { addConsoleFilters(BuildMessageFilter(project, main)) }
            override fun startProcess(): ProcessHandler =
                ProcessHandlerFactory.getInstance().createColoredProcessHandler(command)
        }
    }

    override fun getConfigurationEditor(): SettingsEditor<QuarkdownBuildRunConfiguration> = BuildProfileEditor(project)
}
