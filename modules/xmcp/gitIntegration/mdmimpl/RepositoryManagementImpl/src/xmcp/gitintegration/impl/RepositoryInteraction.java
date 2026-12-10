/*
 * - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
 * Copyright 2026 Xyna GmbH, Germany
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 * - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
 */
package xmcp.gitintegration.impl;



import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

import org.apache.log4j.Logger;
import org.eclipse.jgit.api.AddCommand;
import org.eclipse.jgit.api.CheckoutCommand;
import org.eclipse.jgit.api.CommitCommand;
import org.eclipse.jgit.api.FetchCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.PushCommand;
import org.eclipse.jgit.api.RmCommand;
import org.eclipse.jgit.api.Status;
import org.eclipse.jgit.api.CreateBranchCommand.SetupUpstreamMode;
import org.eclipse.jgit.api.ListBranchCommand;
import org.eclipse.jgit.api.ListBranchCommand.ListMode;
import org.eclipse.jgit.api.PullCommand;
import org.eclipse.jgit.api.errors.CheckoutConflictException;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.InvalidRefNameException;
import org.eclipse.jgit.api.errors.RefAlreadyExistsException;
import org.eclipse.jgit.api.errors.RefNotFoundException;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffEntry.ChangeType;
import org.eclipse.jgit.errors.RevisionSyntaxException;
import org.eclipse.jgit.lib.AnyObjectId;
import org.eclipse.jgit.lib.BranchConfig;
import org.eclipse.jgit.lib.BranchTrackingStatus;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.RepositoryCache;
import org.eclipse.jgit.lib.RepositoryState;
import org.eclipse.jgit.lib.SubmoduleConfig.FetchRecurseSubmodulesMode;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.transport.FetchResult;
import org.eclipse.jgit.treewalk.CanonicalTreeParser;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.PathFilter;
import org.eclipse.jgit.util.FS;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.gip.xyna.CentralFactoryLogging;
import com.gip.xyna.FileUtils;
import com.gip.xyna.XynaFactory;
import com.gip.xyna.utils.collections.Pair;
import com.gip.xyna.utils.collections.lists.StringSerializableList;
import com.gip.xyna.utils.exceptions.XynaException;
import com.gip.xyna.utils.exceptions.utils.XMLUtils;
import com.gip.xyna.xfmg.xfctrl.dependencies.RuntimeContextDependencyManagement;
import com.gip.xyna.xfmg.xfctrl.deploystate.DeploymentItemState;
import com.gip.xyna.xfmg.xfctrl.deploystate.DeploymentItemStateManagement;
import com.gip.xyna.xfmg.xfctrl.deploystate.DeploymentItemStateReport;
import com.gip.xyna.xfmg.xfctrl.deploystate.DisplayState;
import com.gip.xyna.xfmg.xfctrl.revisionmgmt.RevisionManagement;
import com.gip.xyna.xfmg.xfctrl.xmomdatabase.XMOMDatabase.XMOMType;
import com.gip.xyna.xmcp.xfcli.impl.RemovexmomobjectImpl;
import com.gip.xyna.xmcp.xfcli.impl.SavexmomobjectImpl;
import com.gip.xyna.xnwh.exceptions.XNWH_OBJECT_NOT_FOUND_FOR_PRIMARY_KEY;
import com.gip.xyna.xprc.xfractwfe.generation.GenerationBase;
import com.gip.xyna.xprc.xfractwfe.generation.GenerationBase.DeploymentMode;
import com.gip.xyna.xprc.xfractwfe.generation.GenerationBase.WorkflowProtectionMode;

import base.Text;
import xmcp.gitintegration.Filter;
import xmcp.gitintegration.Trigger;
import xmcp.gitintegration.WorkspaceContent;
import xmcp.gitintegration.WorkspaceContentDifferences;
import xmcp.gitintegration.WorkspaceObjectManagement;
import xmcp.gitintegration.impl.RepositoryCredentialsManagement.XynaRepoCredentials;
import xmcp.gitintegration.impl.processing.ReferenceSupport;
import xmcp.gitintegration.impl.references.InternalReference;
import xmcp.gitintegration.impl.references.InternalReference.PreparedReferencedObject;
import xmcp.gitintegration.impl.references.ReferenceObjectType;
import xmcp.gitintegration.impl.references.ReferenceTriggerTime;
import xmcp.gitintegration.repository.Branch;
import xmcp.gitintegration.repository.BranchData;
import xmcp.gitintegration.repository.ChangeSet;
import xmcp.gitintegration.repository.Commit;
import xmcp.gitintegration.repository.PullOutput;
import xmcp.gitintegration.repository.RepositoryConnection;
import xmcp.gitintegration.repository.RepositoryStatus;
import xmcp.gitintegration.repository.RepositoryUser;
import xmcp.gitintegration.repository.WorkspaceConnectionData;
import xmcp.gitintegration.storage.ReferenceStorable;
import xmcp.gitintegration.storage.ReferenceStorage;
import xmcp.gitintegration.storage.UserManagementStorage;
import xmcp.gitintegration.tools.LoadChangesTools;
import xprc.xpce.Workspace;



public class RepositoryInteraction {

  private static Logger logger = CentralFactoryLogging.getLogger(RepositoryInteraction.class);

  private static Map<String, ReentrantLock> repoLocks = new ConcurrentHashMap<>();

  private DeploymentItemStateManagement dism;
  private RepositoryCredentialsManagement credMgmt;


  private DeploymentItemStateManagement getDeploymentItemMgmt() {
    if (dism == null) {
      dism = XynaFactory.getInstance().getFactoryManagement().getXynaFactoryControl().getDeploymentItemStateManagement();
    }
    return dism;
  }


  private RepositoryCredentialsManagement getCredentialsMgmt() {
    if(credMgmt == null) {
      credMgmt = new RepositoryCredentialsManagement();
    }
    return credMgmt;
  }


  private RevisionManagement revisionManagement;


  private RevisionManagement getRevisionMgmt() {
    if (revisionManagement == null) {
      revisionManagement = XynaFactory.getInstance().getFactoryManagement().getXynaFactoryControl().getRevisionManagement();
    }
    return revisionManagement;
  }


  private Repository loadRepo(String repository) throws IOException {
    String repositoryAndPostfix = repository + "/.git";
    validateRepository(repositoryAndPostfix);

    Repository repo = new FileRepositoryBuilder().setGitDir(new File(repositoryAndPostfix)).build();

    if (logger.isDebugEnabled()) {
      logger.debug("tracking branch: " + new BranchConfig(repo.getConfig(), repo.getBranch()).getTrackingBranch());
    }
    return repo;
  }


  public List<? extends Text> getFileContentInCurrentOriginBranch(String repository, String file) throws Exception {
    ReentrantLock lock = getLock(repository);
    if (lock.tryLock(5, TimeUnit.SECONDS)) {
      try {
        return getFileContentInCurrentOriginBranchLocked(repository, file);
      } finally {
        lock.unlock();
      }
    } else {
      throw new RuntimeException("Could not aquire lock for " + repository);
    }
  }


  private List<? extends Text> getFileContentInCurrentOriginBranchLocked(String repository, String file) throws Exception {
    List<Text> ret = new ArrayList<>();
    Repository repo = loadRepo(repository);
    try (Git git = new Git(repo)) {
      BranchTrackingStatus tracking = BranchTrackingStatus.of(repo, repo.getFullBranch());
      String remoteBranch = tracking.getRemoteTrackingBranch();
      ObjectId id = repo.resolve(remoteBranch);
      try (RevWalk revWalk = new RevWalk(repo)) {
        RevCommit commit = revWalk.parseCommit(id);
        ret = getFileContentFromCommit(repo, commit, file);
        revWalk.dispose();
      }
    }
    return ret;
  }


  private List<Text> getFileContentFromCommit(Repository repo, RevCommit commit, String file) throws Exception {
    List<Text> ret = new ArrayList<>();
    RevTree tree = commit.getTree();
    try (TreeWalk treeWalk = new TreeWalk(repo)) {
      treeWalk.addTree(tree);
      treeWalk.setRecursive(true);
      treeWalk.setFilter(PathFilter.create(file));
      while (treeWalk.next()) {
        String path = treeWalk.getPathString();
        if (path.endsWith(".xml")) {
          ObjectId objectId = treeWalk.getObjectId(0);
          ObjectLoader loader = repo.open(objectId);
          Text txt = new Text();
          txt.unversionedSetText(new String(loader.getBytes()));
          ret.add(txt);
        }
      }
    }
    return ret;
  }


  public BranchData listBranches(String repository) throws Exception {
    ReentrantLock lock = getLock(repository);
    if (lock.tryLock(5, TimeUnit.SECONDS)) {
      try {
        return listBranchesLocked(repository);
      } finally {
        lock.unlock();
      }
    } else {
      throw new RuntimeException("Could not aquire lock for " + repository);
    }
  }


  private BranchData listBranchesLocked(String repository) throws Exception {
    BranchData.Builder result = new BranchData.Builder();
    List<Branch> resultBranches = new ArrayList<>();
    Repository repo = loadRepo(repository);
    try (Git git = new Git(repo)) {
      String currentBranchName = repo.getFullBranch();
      List<Ref> branches = git.branchList().setListMode(ListMode.ALL).call();
      for (Ref branch : branches) {
        Branch.Builder branchBuilder = new Branch.Builder();
        branchBuilder.commitHash(branch.getObjectId().getName()).target(branch.getTarget().getName());
        resultBranches.add(branchBuilder.instance());
        boolean isCurrentBranch = Objects.equals(currentBranchName, branch.getName());
        branchBuilder.name(cleanupName(branch.getName()));
        if (isCurrentBranch) {
          result.currentBranch(branchBuilder.instance());
        }
      }
    }
    result.branches(resultBranches);
    return result.instance();
  }


  private String cleanupName(String name) {
    if(name.startsWith("refs/heads/")) {
      return name.substring("refs/heads/".length());
    }
    return name;
  }


  public List<Commit> listCommits(String repository, String branch, int length) throws Exception {
    ReentrantLock lock = getLock(repository);
    if (lock.tryLock(5, TimeUnit.SECONDS)) {
      try {
        return listCommitslocked(repository, branch, length);
      } finally {
        lock.unlock();
      }
    } else {
      throw new RuntimeException("Could not aquire lock for " + repository);
    }
  }


  private List<Commit> listCommitslocked(String repository, String branch, int length) throws Exception {
    List<Commit> result = new ArrayList<>();
    Repository repo = loadRepo(repository);
    try (Git git = new Git(repo)) {
      Iterable<RevCommit> commits = git.log().setMaxCount(length).add(repo.resolve(branch)).call();
      for (RevCommit commit : commits) {
        Commit.Builder builder = new Commit.Builder();
        builder.authorEmail(commit.getAuthorIdent().getEmailAddress());
        builder.authorName(commit.getAuthorIdent().getName());
        builder.commitTime(commit.getAuthorIdent().getWhenAsInstant().toEpochMilli());
        builder.comment(commit.getFullMessage());
        builder.commitHash(commit.toObjectId().getName());
        result.add(builder.instance());
      }
    }
    return result;
  }


  public ChangeSet loadChanges(String repository) throws Exception {
    ReentrantLock lock = getLock(repository);
    if (lock.tryLock(5, TimeUnit.SECONDS)) {
      try {
        return loadChangesLocked(repository);
      } finally {
        lock.unlock();
      }
    } else {
      throw new RuntimeException("Could not aquire lock for " + repository);
    }
  }


  private ChangeSet loadChangesLocked(String repository) throws Exception {
    if (repository == null) { throw new IllegalArgumentException("Parameter repository is empty."); }
    Repository repo = loadRepo(repository);
    return new LoadChangesTools().loadChanges(repository, repo);
  }


  public void push(String repository, String message, boolean dryrun, String user, List<String> filePatterns) throws Exception {
    ReentrantLock lock = getLock(repository);
    if (lock.tryLock(5, TimeUnit.SECONDS)) {
      try {
        pushLocked(repository, message, dryrun, user, filePatterns);
      } finally {
        lock.unlock();
      }
    } else {
      throw new RuntimeException("Could not aquire lock for " + repository);
    }
  }


  private void pushLocked(String repository, String message, boolean dryrun, String user, List<String> filePatterns) throws Exception {
    if (message == null) { throw new IllegalArgumentException("Commit message is empty"); }
    Repository repo = loadRepo(repository);
    GitDataContainer container;

    try (Git git = new Git(repo)) {
      container = fillGitDataContainer(git, repo, repository, user);
      if (dryrun) {
        print(container);
        return;
      }
      processConflicts(container);
      if (!container.pull.isEmpty()) {
        throw new RuntimeException("pulls required: " + String.join(", ", container.pull));
      }
      processPushs(git, repo, container, message, filePatterns);
    }
  }


  private ReentrantLock getLock(String repository) {
    ReentrantLock lock = repoLocks.get(repository);
    if (lock == null) {
      synchronized (repoLocks) {
        lock = repoLocks.get(repository);
        if (lock == null) {
          repoLocks.put(repository, new ReentrantLock());
          lock = repoLocks.get(repository);
        }
      }
    }

    return lock;
  }


  public void checkout(String branch, String repository) throws Exception {
    ReentrantLock lock = getLock(repository);
    if (lock.tryLock(5, TimeUnit.SECONDS)) {
      try {
        checkoutLocked(branch, repository);
      } finally {
        lock.unlock();
      }
    } else {
      throw new RuntimeException("Could not aquire lock for " + repository);
    }
  }


  private void checkoutLocked(String branch, String repository) throws Exception {
    Repository repo = loadRepo(repository);

    try (Git git = new Git(repo)) {
      CanonicalTreeParser oldTreeParser = new CanonicalTreeParser();
      ObjectId oldTreeId = repo.resolve("HEAD^{tree}");
      try (ObjectReader reader = repo.newObjectReader()) {
        oldTreeParser.reset(reader, oldTreeId);
      }

      String remotePrefix = "refs/remotes/";
      String localBranch = branch;
      String remoteBranch = null;
      if (branch.startsWith(remotePrefix)) {
        String remoteName = null;
        for (String remote : repo.getConfig().getSubsections("remote")) {
          if (branch.startsWith(remotePrefix + remote + "/") && (remoteName == null || remote.length() > remoteName.length())) {
            remoteName = remote;
          }
        }
        if (remoteName == null) {
          throw new IllegalArgumentException("No configured remote matches branch " + branch);
        }
        localBranch = branch.substring((remotePrefix + remoteName + "/").length());
        remoteBranch = branch;
      }
      CheckoutCommand checkoutCommand = git.checkout();
      if (existsLocalBranch(git, localBranch)) {
        checkoutCommand.setName(localBranch);
      } else {
        if (remoteBranch == null) {
          remoteBranch = findRemoteBranch(repo, localBranch);
        }
        if (remoteBranch != null && repo.exactRef(remoteBranch) != null) {
          checkoutCommand.setName(localBranch).setCreateBranch(true).setUpstreamMode(SetupUpstreamMode.SET_UPSTREAM)
              .setStartPoint(remoteBranch);
        } else {
          checkoutCommand.setName(branch);
        }
      }
      checkoutCommand.call();

      CanonicalTreeParser newTreeParser = new CanonicalTreeParser();
      ObjectId newTreeId = repo.resolve("HEAD^{tree}");
      try (ObjectReader reader = repo.newObjectReader()) {
        newTreeParser.reset(reader, newTreeId);
      }

      List<DiffEntry> diff = git.diff().setCached(false).setOldTree(oldTreeParser).setNewTree(newTreeParser).call();
      if (diff == null) {
        return;
      }
      for (DiffEntry entry : diff) {
        String path = entry.getChangeType() == ChangeType.ADD ? entry.getNewPath() : entry.getOldPath();
        Pair<String, String> fqnAndWorkspace = getFqnAndWorkspaceFromRepoPath(path, repository);
        if (fqnAndWorkspace == null) {
          continue;
        }
        String fqn = fqnAndWorkspace.getFirst();
        String workspace = fqnAndWorkspace.getSecond();
        if (entry.getChangeType() == ChangeType.ADD) {
          SavexmomobjectImpl saveXmom = new SavexmomobjectImpl();
          saveXmom.saveXmomObject(workspace, fqn, false);
        } else if (entry.getChangeType() == ChangeType.DELETE) {
          RemovexmomobjectImpl removeXmom = new RemovexmomobjectImpl();
          removeXmom.removeXmomObject(workspace, fqn);
        }
      }
    }
  }


  private boolean existsLocalBranch(Git git, String branchName) {
    try {
      ListBranchCommand listBranchCommand = git.branchList();
      listBranchCommand.setListMode(ListBranchCommand.ListMode.ALL);
      List<Ref> refs = listBranchCommand.call();
      for (Ref ref : refs) {
        if (ref.getName().equals("refs/heads/" + branchName)) {
          return true;
        }
      }
      return false;
    } catch (Exception ex) {
      throw new RuntimeException(ex);
    }
  }


  private String findRemoteBranch(Repository repo, String branchName) throws IOException {
    String result = null;
    for (String remote : repo.getConfig().getSubsections("remote")) {
      String refName = "refs/remotes/" + remote + "/" + branchName;
      Ref ref = repo.exactRef(refName);
      if (ref != null && !ref.isSymbolic()) {
        if (result != null) {
          throw new IllegalArgumentException("Branch " + branchName + " exists on multiple remotes; specify a remote ref");
        }
        result = refName;
      }
    }
    return result;
  }


  private GitDataContainer fillGitDataContainer(Git git, Repository repo, String path, String user) throws Exception {
    UserManagementStorage storage = new UserManagementStorage();
    RepositoryUser repoUser = storage.loadUser(user, path);
    GitDataContainer container = new GitDataContainer();
    container.repository = path;
    container.creds = getCredentialsMgmt().createCreds(user, path, repoUser.getRepositoryUsername());
    container.user = repoUser.getRepositoryUsername();
    container.mail = repoUser.getMail();
    fetch(git, repo, container);
    container.localCommitBeforePull = getCommitHash(git, repo, repo.getBranch());
    container.remoteCommit = getCommitHash(git, repo, BranchTrackingStatus.of(repo, repo.getBranch()).getRemoteTrackingBranch());
    loadLocalDiffs(git, container);
    loadRemoteDiffs(git, repo, container);
    processLocalDiffs(container);
    processRemoteDiffs(container);

    return container;
  }


  private String getCommitHash(Git git, Repository repo, String branch) {
    try {
      Iterable<RevCommit> it = git.log().setMaxCount(1).add(repo.resolve(branch)).call();
      for(RevCommit commit : it) {
        return commit.getName();
      }
    } catch (RevisionSyntaxException | GitAPIException | IOException e) {
      return "unknown";
    }

    return  "unknown";
  }


  public PullOutput pull(String repository, boolean dryrun, String user) throws Exception {
    ReentrantLock lock = getLock(repository);
    if (lock.tryLock(5, TimeUnit.SECONDS)) {
      try {
        return pullLocked(repository, dryrun, user);
      } finally {
        lock.unlock();
      }
    } else {
      throw new RuntimeException("Could not aquire lock for " + repository);
    }
  }


  private PullOutput pullLocked(String repository, boolean dryrun, String user) throws Exception {
    Repository repo = loadRepo(repository);
    GitDataContainer container = null;

    try (Git git = new Git(repo)) {
      container = fillGitDataContainer(git, repo, repository, user);

      if (repo.getRepositoryState() == RepositoryState.MERGING) {
        container.creds = null;
        container.warnings.add("Pull aborted. Repository is in merging state.");
        return createPullOutput(container, dryrun);
      }

      if (dryrun) {
        container.creds = null;
        print(container);
        return createPullOutput(container, dryrun);
      }
      processConflicts(container);
      processReverts(git, repo, container);
      processPulls(git, repo, container);
      processObjects(repo, container);
      updateSplit(repository, container);
      processWorkspaceConfig(repo, container);
    } catch(Exception e) {
      if(container != null) {
        container.creds = null;
        PullOutput output = createPullOutput(container, dryrun);
        output.unversionedSetException(e.getMessage());
        logger.error("Exception during pull", e);
        return output;
      } else {
        PullOutput.Builder output = new PullOutput.Builder();
        output.exception(e.getMessage());
        output.executions(Collections.emptyList());
        output.localChanges(Collections.emptyList());
        output.remoteChanges(Collections.emptyList());
        output.openedWorkspaceDiffLists(Collections.emptyList());
        output.conflicts(Collections.emptyList());
        output.reverts(Collections.emptyList());
        output.repository(repository);
        return output.instance();
      }
    }
    return createPullOutput(container, dryrun);
  }


  private void processObjects(Repository repo, GitDataContainer container) {
    ReferenceSupport referenceSupport = new ReferenceSupport();

    Map<Long, List<ObjectToDeploy>> toDeployByRevision = processExecs(container);
    Map<Long, Set<PreparedReferencedObject>> referencesByRevision = prepareReferences(container);

    Set<Long> revisions = new HashSet<Long>();
    revisions.addAll(toDeployByRevision.keySet());
    revisions.addAll(referencesByRevision.keySet());

    List<Long> revisionsSorted = sortRevisions(revisions);
    List<ObjectException> exceptions = new ArrayList<>();

    for (Long revision : revisionsSorted) {
      Set<PreparedReferencedObject> refsInRevision = referencesByRevision.getOrDefault(revision, Collections.emptySet());
      Set<ObjectToDeploy> objsToDeployInRev = new HashSet<>(toDeployByRevision.getOrDefault(revision, Collections.emptyList()));

      //  trigger references [before]
      referenceSupport.triggerReferences(revision, refsInRevision, ReferenceTriggerTime.BEFORE_DEPLOY);

      // add DataType references to deploy set
      List<PreparedReferencedObject> refDatatypes = null;
      refDatatypes = refsInRevision.stream().filter(x -> x.objectType() == ReferenceObjectType.DATATYPE).toList();
      for (PreparedReferencedObject obj : refDatatypes) {
        String fileName = GenerationBase.getFileLocationOfXmlNameForSaving(obj.objectName(), revision) + ".xml";
        objsToDeployInRev.add(new ObjectToDeploy(obj.objectName(), fileName));
      }

      deployRevision(revision, objsToDeployInRev, exceptions);

      // trigger references [after]
      referenceSupport.triggerReferences(revision, refsInRevision, ReferenceTriggerTime.AFTER_DEPLOY);
      try {
        String workspaceName = XynaFactory.getInstance().getFactoryManagement().getXynaFactoryControl().getRevisionManagement()
            .getWorkspace(revision).getName();
        Optional<RepositoryConnectionStorable> optCon = RepositoryManagementImpl.loadRepositoryConnectionForWorkspace(workspaceName);
        if (optCon.isEmpty()) {
          container.warnings.add("Could not find repository connection for revision " + revision);
          continue;
        }
        String wsConfigPath = optCon.get().getSubpath() + ("none".equals(optCon.get().getSplittype()) ? "/workspace.xml" : "/config/");
        WorkspaceContent wscAfter = createWorkspaceContentFromCommit(repo, container, wsConfigPath, container.remoteCommit);

        //deploy trigger and filter
        List<Trigger> triggerObjs =
            wscAfter.getWorkspaceContentItems().stream().filter(x -> x instanceof Trigger).map(x -> (Trigger) x).toList();
        List<String> triggers =
            refsInRevision.stream().filter(x -> x.objectType() == ReferenceObjectType.TRIGGER).map(x -> x.objectName()).toList();

        List<Trigger> triggersToDeploy = triggerObjs.stream().filter(x -> triggers.contains(x.getTriggerName())).toList();
        StringSerializableList<String> ssl = StringSerializableList.autoSeparator(String.class, ":|/;\\@-_.+#=[]?§$%&!", ':');
        for(Trigger trigger : triggersToDeploy) {
          String[] jarFiles = ssl.deserializeFromString(trigger.getJarfiles()).toArray(new String[]{});
          String[] sharedLibs = ssl.deserializeFromString(trigger.getSharedlibs()).toArray(new String[]{});
          File[] jars = new File[jarFiles.length];
          int idx = 0;
          List<File> candidateFiles = refsInRevision.stream().filter(x -> x.objectName().equals(trigger.getTriggerName())).findFirst().get().files();
          for (String jarFile : jarFiles) {
            base.File file = candidateFiles.stream().filter(x -> x.getName().equals(jarFile)).map(x -> new base.File(x.getAbsolutePath())).findFirst().get();
            jars[idx++] = new File(file.getPath());
          }
          XynaFactory.getInstance().getActivation().getActivationTrigger().addTrigger(trigger.getTriggerName(), jars, trigger.getFQTriggerClassName(), sharedLibs);
        }

        List<Filter> filterObjs =
            wscAfter.getWorkspaceContentItems().stream().filter(x -> x instanceof Filter).map(x -> (Filter) x).toList();
        List<String> filters =
            refsInRevision.stream().filter(x -> x.objectType() == ReferenceObjectType.FILTER).map(x -> x.objectName()).toList();
        List<Filter> filtersToDeploy = filterObjs.stream().filter(x -> filters.contains(x.getFilterName())).toList();
        for(Filter item : filtersToDeploy) {
          String[] jarFiles = ssl.deserializeFromString(item.getJarfiles()).toArray(new String[]{});
          File[] jarFilesArray = new File[jarFiles.length];
          int idx = 0;
          List<File> candidateFiles = refsInRevision.stream().filter(x -> x.objectName().equals(item.getFilterName())).findFirst().get().files();
          for (String jarFile : jarFiles) {
            base.File file = candidateFiles.stream().filter(x -> x.getName().equals(jarFile)).map(x -> new base.File(x.getAbsolutePath())).findFirst().get();
            jarFilesArray[idx++] = new File(file.getPath());
          }
          String[] sharedLibs = ssl.deserializeFromString(item.getSharedlibs()).toArray(new String[] {});
          XynaFactory.getInstance().getActivation().getActivationTrigger().addFilter(item.getFilterName(), jarFilesArray,
                                                                                     item.getFQFilterClassName(), item.getTriggerName(),
                                                                                     sharedLibs, item.getDescription(), revision);
        }

      } catch(Exception e) {
        container.warnings.add("Could not deploy triggers and filters in revision " + revision);
      }
    }

    if (!exceptions.isEmpty()) {
      List<String> e = exceptions.stream().map(this::formatXmomRegistrationException).collect(Collectors.toList());
      container.warnings.addAll(e);
    }
  }


  private void processWorkspaceConfig(Repository repo, GitDataContainer container) throws Exception {
    String fromHash = container.localCommitBeforePull;
    String toHash = container.remoteCommit;

    Set<String> changedWorkspacePaths = new HashSet<>();
    Map<String, String> rtcMap = new HashMap<>();
    List<? extends RepositoryConnectionStorable> connections = RepositoryManagementImpl.loadConnectionsForSingleRepository(container.repository);
    for (RepositoryConnectionStorable connection : connections) {
      String filter = "none".equals(connection.getSplittype()) ? "/workspace.xml" : "/config/";
      String path = connection.getSubpath() + filter;
      for (String change : container.pull) {
        if (change.startsWith(path)) {
          changedWorkspacePaths.add(path);
          rtcMap.put(path, connection.getWorkspacename());
        }
      }
    }

    for(String changedWorkspacePath : changedWorkspacePaths) {
      WorkspaceContent before = createWorkspaceContentFromCommit(repo, container, changedWorkspacePath, fromHash);
      WorkspaceContent after = createWorkspaceContentFromCommit(repo, container, changedWorkspacePath, toHash);
      
      WorkspaceContentDifferences cmp = WorkspaceObjectManagement.compareWorkspaceContent(before, after);
      if(cmp.getListId() != -1l) {
        container.diffListIds.add(rtcMap.get(changedWorkspacePath) + ": " + cmp.getListId());
      }
    }
  }

  private WorkspaceContent createWorkspaceContentFromCommit(Repository repo, GitDataContainer container, String path, String commitHash) throws Exception {
    AnyObjectId id = ObjectId.fromString(commitHash);
    RevCommit commit = repo.parseCommit(id);
    List<Text> workspaceXmlFiles = getFileContentFromCommit(repo, commit, path);
    return WorkspaceObjectManagement.createWorkspaceContentFromText(workspaceXmlFiles);
  }

  private PullOutput createPullOutput(GitDataContainer data, boolean dryrun) {

    List<String> localChanges = data.localDiffs == null ? Collections.emptyList() : data.localDiffs.stream().map(this::convertDiffEntry).collect(Collectors.toList());
    List<String> remoteChanges = data.remoteDiffs == null ? Collections.emptyList() : data.remoteDiffs.stream().map(this::convertDiffEntry).collect(Collectors.toList());
    List<String> reverts = new ArrayList<String>();
    if(data.revert != null) { 
      reverts.addAll(data.revert);
    }
    if(data.lAddrAddReverts != null) {
      reverts.addAll(data.lAddrAddReverts);
    }
    PullOutput.Builder builder = new PullOutput.Builder();
    builder.conflicts(data.conflicts);
    builder.dryrun(dryrun);
    builder.exception(null);
    builder.executions(data.exec == null ? Collections.emptyList() : data.exec.stream().map(x -> x.execType + " " + x.repoPath).collect(Collectors.toList()));
    builder.localChanges(localChanges);
    builder.localCommitBeforePull(data.localCommitBeforePull); 
    builder.openedWorkspaceDiffLists(data.diffListIds);
    builder.remoteChanges(remoteChanges);
    builder.remoteCommit(data.remoteCommit);
    builder.repository(data.repository);
    builder.reverts(reverts);
    builder.warnings(data.warnings);
    builder.newWorkspaces(data.newWorkspaces);
    return builder.instance();
  }

  private String convertDiffEntry(DiffEntry entry) {
    String path = entry.getChangeType() == ChangeType.DELETE ? entry.getOldPath() : entry.getNewPath();
    return String.format("%s %s", entry.getChangeType().name(), path);
  }

  private void print(GitDataContainer container) {
    if (logger.isDebugEnabled()) {
      logger.debug(container.toString());
    }
  }


  private void validateRepository(String repository) {
    if (!RepositoryCache.FileKey.isGitRepository(new File(repository), FS.DETECTED)) {
      throw new RuntimeException("Not a repository: " + repository);
    }

    //check repository connection storable

    if (logger.isDebugEnabled()) {
      logger.debug("valid repository detected at " + repository);
    }
  }


  private Map<Long, Set<PreparedReferencedObject>> prepareReferences(GitDataContainer container) {
    ReferenceSupport referenceSupport = new ReferenceSupport();
    ReferenceStorage storage = new ReferenceStorage();
    Map<Long, Set<PreparedReferencedObject>> result = new HashMap<>();
    List<ReferenceStorable> references = storage.getAllReferences();
    Map<Long, List<InternalReference>> groupedbyRev = new HashMap<>();
    Map<String, RepositoryConnection> repoConnectionCache = new HashMap<>();
    Map<String, Long> revisionCache = new HashMap<>();

    for (String repoPath : container.pull) {
      Pair<String, String> fqnAndWs = getFqnAndWorkspaceFromRepoPath(repoPath, container.repository);
      if (fqnAndWs != null) {
        //changes to a datatype with reference?
        String ws = fqnAndWs.getSecond();
        Long revision = revisionCache.computeIfAbsent(ws, this::getRevision);
        RepositoryConnection con = repoConnectionCache.computeIfAbsent(ws, RepositoryManagementImpl::getRepositoryConnection);
        if (con == null) {
          if (logger.isErrorEnabled()) {
            logger.error("Could not find a repositoryConnection for '" + ws + "'.");
          }
          continue;
        }

        List<ReferenceStorable> opt = references.stream().filter(x -> matchNameAndRevision(x, fqnAndWs.getFirst(), revision)).toList();
        for (ReferenceStorable ref : opt) {
          InternalReference internalRef = referenceSupport.convert(ref, con.getPath());
          addEntry(groupedbyRev, revision, internalRef);
        }
      } else {
        //changes to a referenced file?
        //find referenceStorable for reference
        List<ReferenceStorable> list = references.stream().filter(x -> repoPath.startsWith(x.getPath())).toList();
        for (ReferenceStorable ref : list) {
          String wsName = getWorkspace(ref.getWorkspace()).getName();
          RepositoryConnection con = repoConnectionCache.computeIfAbsent(wsName, RepositoryManagementImpl::getRepositoryConnection);
          InternalReference internalRef = referenceSupport.convert(ref, con.getPath());
          addEntry(groupedbyRev, ref.getWorkspace(), internalRef);
        }
      }
    }
    
    for (Entry<Long, List<InternalReference>> kvp : groupedbyRev.entrySet()) {
      result.put(kvp.getKey(), new HashSet<>());
      Map<String, List<File>> filesByObject = referenceSupport.prepareReferences(kvp.getValue(), kvp.getKey());
      for (Entry<String, List<File>> fileEntry : filesByObject.entrySet()) {
        Optional<ReferenceStorable> optStorable;
        optStorable = references.stream().filter(x -> Objects.equals(x.getObjectName(), fileEntry.getKey())).findFirst();
        if (optStorable.isEmpty()) {
          continue;
        }
        ReferenceObjectType objType = ReferenceObjectType.valueOf(optStorable.get().getObjecttype());
        PreparedReferencedObject preparedObject;
        preparedObject = new PreparedReferencedObject(fileEntry.getKey(), objType, kvp.getValue(), fileEntry.getValue());
        result.get(kvp.getKey()).add(preparedObject);
      }
    }

    return result;
  }


  private void updateSplit(String repository, GitDataContainer container) {
    List<String> workspaceXmlFiles = container.pull.stream().filter(x -> x.endsWith("/workspace.xml")).collect(Collectors.toList());
    for(String workspaceXml : workspaceXmlFiles) {
      if(isWorkspaceConfig(workspaceXml, repository)) {
        RepositoryConnectionStorable storable = getRepoConnectionStorable(workspaceXml, repository);
        if(storable == null) {
          continue;
        }
        base.File completePath = new base.File(String.format("%s/%s", repository, workspaceXml));
        WorkspaceContent content = WorkspaceObjectManagement.createWorkspaceContentFromFile(completePath);
        if(content.getSplit() != null && content.getSplit().equals(storable.getSplittype())) {
          if(logger.isInfoEnabled()) {
            logger.info("Update split type of " + repository + " to " + content.getSplit());
          }
          storable.setSplittype(content.getSplit());
          RepositoryManagementImpl.persistRepositoryConnectionStorable(storable);
        }
      }
    }
  }

  private Workspace getWorkspace(Long revision) {
    try {
      return new Workspace(XynaFactory.getInstance().getFactoryManagement().getXynaFactoryControl().getRevisionManagement()
          .getWorkspace(revision).getName());
    } catch (XNWH_OBJECT_NOT_FOUND_FOR_PRIMARY_KEY e) {
      throw new RuntimeException(e);
    }
  }


  private void addEntry(Map<Long, List<InternalReference>> grouped, Long revision, InternalReference ref) {
    grouped.putIfAbsent(revision, new ArrayList<>());
    grouped.get(revision).add(ref);
  }


  private boolean matchNameAndRevision(ReferenceStorable s, String fqn, Long revision) {
    return fqn.equals(s.getObjectName()) && revision == s.getWorkspace();
  }
  
  private Map<Long, List<ObjectToDeploy>> processExecs(GitDataContainer container) {
    List<PullExec> execs = container.exec;

    List<ObjectException> exceptions = new ArrayList<>();
    Map<Long, List<ObjectToDeploy>> toDeployByRevision = new HashMap<>();
    for (PullExec exec : execs) {
      String repoPath = exec.repoPath;
      String filePath = Path.of(container.repository, repoPath).toString();
      Pair<String, String> fqnAndWorkspace = getFqnAndWorkspaceFromRepoPath(repoPath, container.repository);
      if (fqnAndWorkspace == null) {
        exceptions.add(new ObjectException(exec.execType, "unknown", exec.repoPath));
        continue;
      }
      String fqn = fqnAndWorkspace.getFirst();
      String workspace = fqnAndWorkspace.getSecond();
      RemovexmomobjectImpl removeXmom = new RemovexmomobjectImpl();
      SavexmomobjectImpl saveXmom = new SavexmomobjectImpl();
      try {
        if (exec.execType == PullExecType.delete) {
          removeXmom.removeXmomObject(workspace, fqn);
        } else if(exec.execType == PullExecType.save) {
          saveXmom.saveXmomObject(workspace, fqn, false);
        } else {
          saveXmom.saveXmomObject(workspace, fqn, false);
          Long revision = getRevisionMgmt().getRevision(null, null, workspace);
          toDeployByRevision.putIfAbsent(revision, new ArrayList<ObjectToDeploy>());
          toDeployByRevision.get(revision).add(new ObjectToDeploy(fqn, filePath));
        }
      } catch (Exception e) {
        exceptions.add(new ObjectException(exec.execType, workspace, fqn));
      }
    }

    if (!exceptions.isEmpty()) {
      List<String> e = exceptions.stream().map(this::formatXmomRegistrationException).collect(Collectors.toList());
      container.warnings.addAll(e);
    }
    return toDeployByRevision;
  }


  private List<Long> sortRevisions(Set<Long> revisions) {
    RuntimeContextDependencyManagement rtcMgmt =
        XynaFactory.getInstance().getFactoryManagement().getXynaFactoryControl().getRuntimeContextDependencyManagement();
    List<Long> revisionsOrdered = new ArrayList<>();
    for (Long candidate : revisions) {
      sortRevision(candidate, revisionsOrdered, revisions, rtcMgmt);
    }

    return revisionsOrdered;
  }


  private void sortRevision(Long candidate, List<Long> sorted, Set<Long> relevantRevisions, RuntimeContextDependencyManagement rtcMgmt) {
    if (sorted.contains(candidate)) {
      return;
    }
    Set<Long> dependencies = new HashSet<>();
    rtcMgmt.getDependenciesRecursivly(candidate, dependencies);
    //remove unrelated and already processed revisions
    dependencies.removeIf(x -> sorted.contains(x) || !relevantRevisions.contains(x));
    if (dependencies.isEmpty()) {
      sorted.add(candidate);
      return;
    }
    for (Long dependency : dependencies) {
      sortRevision(dependency, sorted, relevantRevisions, rtcMgmt);
    }
    sorted.add(candidate);
  }


  private void deployRevision(Long revision, Set<ObjectToDeploy> objectFiles, List<ObjectException> exceptions) {
    if (logger.isDebugEnabled()) {
      logger.debug("depolying " + objectFiles.size() + " objects in revision " + revision);
    }

    String workspace = getWorkspace(revision).getName();
    Map<XMOMType, List<String>> items = new HashMap<>();

    for (ObjectToDeploy objectToDeploy : objectFiles) {
      Optional<XMOMType> type = determineXmomType(objectToDeploy.fileName);
      if (type.isEmpty()) {
        exceptions.add(new ObjectException(PullExecType.deploy, workspace, objectToDeploy.fqn));
        continue;
      }
      items.putIfAbsent(type.get(), new LinkedList<String>());
      items.get(type.get()).add(objectToDeploy.fqn);
    }
    try {
      GenerationBase.deploy(items, DeploymentMode.codeChanged, false, WorkflowProtectionMode.FORCE_DEPLOYMENT, revision, "gitIntegration");
    } catch (Exception e) {
      List<String> objs = objectFiles.stream().map(x -> x.fqn).collect(Collectors.toList());
      exceptions.add(new ObjectException(PullExecType.deploy, workspace, String.join(",", objs)));
    }
  }


  private Optional<XMOMType> determineXmomType(String fileName) {
    try {
      Document d = XMLUtils.parse(new File(fileName.toString()), true);
      Element rootElement = d.getDocumentElement();
      return Optional.of(XMOMType.getXMOMTypeByRootTag(rootElement.getTagName()));
    } catch (Exception e) {
      return Optional.empty();
    }
  }

  private HashMap<String, List<? extends RepositoryConnectionStorable>> repoCache = new HashMap<>();


  private RepositoryConnectionStorable getRepoConnectionStorable(String pathInRepo, String repository) {
    if (logger.isDebugEnabled()) {
      logger.debug("getSubPathAndWorkspace for " + repository + " pathInRepo: " + pathInRepo);
    }
    List<? extends RepositoryConnectionStorable> candidates = repoCache.get(repository);
    if (candidates == null) {
      candidates = RepositoryManagementImpl.loadConnectionsForSingleRepository(repository);
      repoCache.put(repository, candidates);
    }

    if (logger.isDebugEnabled()) {
      logger.debug("getSubPathAndWorkspace candidates: " + candidates.size());
    }

    Optional<? extends RepositoryConnectionStorable> o = candidates.stream().filter(x -> pathInRepo.startsWith(x.getSubpath() + "/")).findAny();

    if (logger.isDebugEnabled()) {
      System.out.println("getSubPathAndWorkspace result: " + (o.isEmpty() ? "null" : o.get()));
    }

    return o.isEmpty() ? null : o.get();
  }



  private boolean isWorkspaceConfig(String pathInRepo, String repository) {
    RepositoryConnectionStorable storable = getRepoConnectionStorable(pathInRepo, repository);
    if (storable == null) {
      if (logger.isDebugEnabled()) {
        logger.debug("Could not find entry for repository " + repository + " matching RepoPath: " + pathInRepo);
      }
      return false;
    }   

    String subPath = storable.getSubpath();
    boolean isWorkspaceXml = pathInRepo.equals(subPath + "/" + RepositoryManagementImpl.WORKSPACE_XML);
    boolean isInConfigFolder = pathInRepo.startsWith(subPath + "/" + RepositoryManagementImpl.CONFIG + "/");
    return  isWorkspaceXml || isInConfigFolder; 
  }

  /**
   * returns null if repoPath does not belong to an XMOM object
   */
  private Pair<String, String> getFqnAndWorkspaceFromRepoPath(String pathInRepo, String repository) {

    RepositoryConnectionStorable storable = getRepoConnectionStorable(pathInRepo, repository);

    if (storable == null) {
      if (logger.isDebugEnabled()) {
        logger.debug("Could not find entry for repository " + repository + " matching RepoPath: " + pathInRepo);
      }
      return null;
    }

    String workspace = storable.getWorkspacename();
    String subPath = storable.getSubpath();
    int offset = storable.getSavedinrepo() ? 11 : 5; // 5 => XMOM/, 12 => saved/XMOM/

    if (pathInRepo.length() < subPath.length() + offset) {
      if (logger.isDebugEnabled()) {
        String msg = "repoPath length to short: %s - %s < %s [subPath] %s [offset]";
        logger.debug(String.format(msg, pathInRepo, pathInRepo.length(), subPath.length()));
      }
      return null;
    }

    if (!isXmom(pathInRepo, subPath, storable.getSavedinrepo())) {
      if (logger.isDebugEnabled()) {
        logger.debug("Not a xmom (not in " + (storable.getSavedinrepo() ? "saved/XMOM" : "XMOM)"));
      }
      return null;
    }

    String fqn = pathInRepo.substring(subPath.length() + offset + 1).replace('/', '.'); // +1 for "/"
    fqn = fqn.substring(0, fqn.length() - 4); //remove .xml
    if (logger.isDebugEnabled()) {
      logger.debug("fqn derived repoPath: " + fqn + " from " + pathInRepo);
    }
    return new Pair<>(fqn, workspace);
  }


  private boolean isXmom(String pathInRepo, String subPath, boolean savedinrepo) {
    String path = pathInRepo.substring(subPath.length());

    if (logger.isDebugEnabled()) {
      logger.debug("pathInRepo: " + pathInRepo + ", subPath: " + subPath + " -- path: " + path);
    }

    if (savedinrepo && path.startsWith("/saved/XMOM/")) {
      return true;
    } else if (!savedinrepo && path.startsWith("/XMOM/")) {
      return true;
    }

    return false;
  }


  private String formatXmomRegistrationException(ObjectException input) {
    StringBuilder sb = new StringBuilder();
    sb.append("Could not ").append(input.type()).append(" '");
    sb.append(input.objectName()).append("' in workspace '");
    sb.append(input.workspace()).append("'.");
    return sb.toString();
  }


  private void processPulls(Git git, Repository repository, GitDataContainer container) throws Exception {
    boolean stashRequired = !container.lAddrAddReverts.isEmpty() || container.localDiffs.size() > container.revert.size();
    if(stashRequired) {
      git.stashCreate().setIncludeUntracked(true).call();
    }
    PullCommand cmd = git.pull();
    getCredentialsMgmt().addCredentialsToCommand(cmd, repository, container.creds);
    cmd.setRecurseSubmodules(readFetchRecurseSubmodulesMode());
    cmd.call();

    if(stashRequired) {
      if (!container.lAddrAddReverts.isEmpty()) {
        git.checkout().addPaths(container.lAddrAddReverts).call();
        for (String toDelete : container.lAddrAddReverts) {
          File toDeleteFile = new File(toDelete);
          FileUtils.deleteFileWithRetries(toDeleteFile);
        }
      }

      git.stashApply().call();
      git.stashDrop().call();
  
      if (!container.lAddrAddReverts.isEmpty()) {
        git.checkout().addPaths(container.lAddrAddReverts).call();
      }
    }

  }


  private void processConflicts(GitDataContainer container) {
    if (!container.conflicts.isEmpty()) {
      throw new RuntimeException("Conflicts found for: " + String.join(", ", container.conflicts));
    }
  }


  private void processReverts(Git git, Repository repo, GitDataContainer container)
      throws RefAlreadyExistsException, RefNotFoundException, InvalidRefNameException, CheckoutConflictException, GitAPIException {
    if (container.revert.isEmpty()) {
      return;
    }
    git.checkout().addPaths(container.revert).call();
    if (logger.isDebugEnabled()) {
      logger.debug("Reverted " + container.revert.size() + " files");
    }
  }


  private void processRemoteDiffs(GitDataContainer container) {
    for (DiffEntry entry : container.remoteDiffs) {
      Optional<DiffEntry> localCandidate = container.localDiffs.stream().filter(x -> pathMatch(entry, x)).findAny();
      if (!localCandidate.isEmpty()) {
        continue; //=> if there is a match, we processed it already;
      }


      String path = entry.getChangeType() == ChangeType.ADD ? entry.getNewPath() : entry.getOldPath();
      if (getFqnAndWorkspaceFromRepoPath(path, container.repository) != null) {
        PullExecType command = PullExecType.convert(entry.getChangeType());
        container.exec.add(new PullExec(command, path));
      }
      container.pull.add(path);
    }
  }


  private void processLocalDiffs(GitDataContainer container) {

    if (logger.isDebugEnabled()) {
      logger.debug("Processing " + container.localDiffs.size() + " local diffs");
    }

    for (DiffEntry entry : container.localDiffs) {
      Optional<DiffEntry> remoteCandidate = container.remoteDiffs.stream().filter(x -> pathMatch(entry, x)).findAny();
      String repoPath = entry.getChangeType() == ChangeType.DELETE ? entry.getOldPath() : entry.getNewPath();
      if (remoteCandidate.isEmpty()) {
        container.push.add(repoPath);
        if (logger.isDebugEnabled()) {
          logger.debug("push: " + entry);
        }
        continue;
      }
      DiffEntry remoteEntry = remoteCandidate.get();

      if (logger.isDebugEnabled()) {
        logger.debug("Match localEntry: " + entry + " with remote entry: " + remoteEntry);
        logger.debug("  " + entry.getNewPath() + " -- old: " + entry.getOldPath());
      }

      if(isWorkspaceConfig(repoPath, container.repository)) {
        container.revert.add(repoPath);
        container.pull.add(repoPath);
        continue;
      }

      boolean saved_equals_deployed = false;
      Pair<String, String> fqnAndWorkspace = getFqnAndWorkspaceFromRepoPath(repoPath, container.repository);
      if (fqnAndWorkspace != null) {
        Long revision = getRevision(fqnAndWorkspace.getSecond());
        saved_equals_deployed = calc_savedEqualsDeployed(fqnAndWorkspace.getFirst(), revision);
      }
      switch (entry.getChangeType()) {
        case ADD :
          processLocalAdded(entry, remoteEntry, saved_equals_deployed, container);
          break;
        case MODIFY :
          processLocalModified(entry, remoteEntry, saved_equals_deployed, container);
          break;
        case DELETE :
          processLocalDeleted(entry, remoteEntry, saved_equals_deployed, container);
          break;
        default :
          //remote unchanged
          break;
      }
    }
  }


  private Long getRevision(String workspaceName) {
    try {
      return getRevisionMgmt().getRevision(null, null, workspaceName);
    } catch (XynaException e) {
      throw new RuntimeException(e);
    }
  }


  private boolean calc_savedEqualsDeployed(String fqName, Long revision) {
    DeploymentItemState deploymentItemState = getDeploymentItemMgmt().get(fqName, revision);

    if (deploymentItemState == null) {
      if (logger.isDebugEnabled()) {
        logger.debug("unknown object: " + fqName + " in revision " + revision);
      }
      return false;
    }

    DeploymentItemStateReport report = deploymentItemState.getStateReport();
    if (report == null) {
      if (logger.isDebugEnabled()) {
        logger.debug("unknown object: " + fqName + " in revision " + revision);
      }
      return false;
    }
    return DisplayState.DEPLOYED.equals(report.getState());
  }


  private void processLocalDeleted(DiffEntry localEntry, DiffEntry remoteEntry, boolean saved_equals_deployed, GitDataContainer container) {
    switch (remoteEntry.getChangeType()) {
      case MODIFY :
        container.conflicts.add(remoteEntry.getNewPath());
        break;
      case DELETE :
        container.pull.add(localEntry.getOldPath());
        break;
      default :
        throw new RuntimeException("Inconsistency. " + localEntry + " - " + remoteEntry);
    }
  }


  private void processLocalModified(DiffEntry localEntry, DiffEntry remoteEntry, boolean saved_eq_deployed, GitDataContainer container) {
    switch (remoteEntry.getChangeType()) {
      case MODIFY :
        if (saved_eq_deployed) {
          container.exec.add(new PullExec(PullExecType.save, localEntry.getNewPath()));
          container.revert.add(localEntry.getNewPath());
          container.pull.add(localEntry.getNewPath());
        } else {
          if (logger.isDebugEnabled()) {
            logger.debug("Conflict for: " + localEntry.getNewPath() + " - local Modified, remote modified, saved != deployed");
          }
          container.conflicts.add(localEntry.getNewPath());
        }
        break;
      case DELETE :
        if (logger.isDebugEnabled()) {
          logger.debug("Conflict for: " + localEntry.getNewPath() + " - local Modified, remote deleted");
        }
        container.conflicts.add(localEntry.getNewPath());
        break;
      default :
        throw new RuntimeException("Inconsistency. " + localEntry + " - " + remoteEntry);
    }
  }


  private void processLocalAdded(DiffEntry localEntry, DiffEntry remoteEntry, boolean saved_equals_deployed, GitDataContainer container) {
    if (remoteEntry.getChangeType() != ChangeType.ADD) {
      if (logger.isDebugEnabled()) {
        logger.debug("local added, remote " + remoteEntry.getChangeType());
      }
      return;
    }
    if (!saved_equals_deployed) {
      if (logger.isDebugEnabled()) {
        logger.debug("Conflict for: " + localEntry.getNewPath() + " - local Added, remote added, saved != deployed");
      }
      container.conflicts.add(localEntry.getNewPath());
      return;
    } else {
      container.exec.add(new PullExec(PullExecType.save, localEntry.getNewPath()));
      container.revert.add(localEntry.getNewPath());
      container.lAddrAddReverts.add(localEntry.getNewPath());
    }

  }


  private boolean pathMatch(DiffEntry e1, DiffEntry e2) {
    boolean e1_oldPath = e1.getOldPath() != null && e1.getOldPath() != DiffEntry.DEV_NULL;
    boolean e1_newPath = e1.getNewPath() != null && e1.getNewPath() != DiffEntry.DEV_NULL;
    return (e1_oldPath && (Objects.equals(e1.getOldPath(), e2.getOldPath()) || Objects.equals(e1.getOldPath(), e2.getNewPath())))
        || (e1_newPath && (Objects.equals(e1.getNewPath(), e2.getOldPath()) || Objects.equals(e1.getNewPath(), e2.getNewPath())));
  }


  private void loadLocalDiffs(Git git, GitDataContainer container) throws Exception {
    List<DiffEntry> diff = git.diff().call();
    container.localDiffs.addAll(diff);
    if (logger.isDebugEnabled()) {
      logger.debug("added " + diff.size() + " local diffs.");
    }
  }


  private void loadRemoteDiffs(Git git, Repository repository, GitDataContainer container) throws Exception {
    CanonicalTreeParser treeParser = new CanonicalTreeParser();
    ObjectId treeId = repository.resolve("HEAD^{tree}");

    if (logger.isDebugEnabled()) {
      logger.debug("local treeId: " + treeId.getName());
    }

    try (ObjectReader reader = repository.newObjectReader()) {
      treeParser.reset(reader, treeId);
    }

    CanonicalTreeParser newTreeParser = new CanonicalTreeParser();
    String revStr = getTrackingBranch(repository) + "^{tree}";
    ObjectId oldTreeId = repository.resolve(revStr);
    if (logger.isDebugEnabled()) {
      logger.debug("remote treeId: " + oldTreeId.getName() + " from " + revStr);
    }
    try (ObjectReader reader = repository.newObjectReader()) {
      newTreeParser.reset(reader, oldTreeId);
    }

    List<DiffEntry> diff = git.diff().setCached(false).setOldTree(treeParser).setNewTree(newTreeParser).call();
    container.remoteDiffs = diff;

    if (logger.isDebugEnabled()) {
      String diffs = String.join(", ", diff.stream().map(x -> x.toString()).collect(Collectors.toList()));
      logger.debug("added " + diff.size() + " remote diffs. " + diffs);
    }
    loadNewWorkspaces(git, repository, container, diff);
  }


  private void loadNewWorkspaces(Git git, Repository repository, GitDataContainer container, List<DiffEntry> diffs) {
    String path = container.repository;
    //find new workspace.xml files - entries are paths relative to repository root
    List<String> newWorkspaceXmlPaths = new ArrayList<>();
    for (DiffEntry entry : diffs) {
      if (entry.getChangeType() == ChangeType.ADD && Path.of(entry.getNewPath()).getFileName().toString().equals("workspace.xml")) {
        newWorkspaceXmlPaths.add(entry.getNewPath());
      }
    }

    List<WorkspaceConnectionData> newConnections = new ArrayList<>();
    for (String workspaceXmlPath : newWorkspaceXmlPaths) {
      try {
        String contentXml = readRemoteFile(repository, workspaceXmlPath, getTrackingBranch(repository));
        Text contentAsText = new Text.Builder().text(contentXml).instance();
        WorkspaceContent content = WorkspaceObjectManagement.createWorkspaceContentFromText(List.of(contentAsText));
        String wsName = content.getWorkspaceName();
        WorkspaceConnectionData.Builder connection = new WorkspaceConnectionData.Builder();
        connection.full(false);
        connection.path(path);
        connection.setup(true);
        connection.workspace(wsName);
        newConnections.add(connection.instance());
      } catch (Exception e) {
        container.warnings.add("Could not read workspace.xml from remote at " + workspaceXmlPath);
      }
    }

    Collections.sort(newConnections, (w1, w2) -> w1.getWorkspace().compareTo(w2.getWorkspace()));
    container.newWorkspaces = newConnections;
  }


  private String readRemoteFile(Repository repository, String file, String revString) throws Exception {
    try (RevWalk revWalk = new RevWalk(repository)) {
      ObjectId branchId = repository.resolve(revString);
      RevCommit commit = revWalk.parseCommit(branchId);
      try (TreeWalk treeWalk = new TreeWalk(repository)) {
        treeWalk.addTree(commit.getTree());
        treeWalk.setRecursive(true);
        treeWalk.setFilter(PathFilter.create(file));
        if (!treeWalk.next()) {
          return null;
        }
        return new String(repository.open(treeWalk.getObjectId(0)).getBytes());
      }
    }
  }


  private String getTrackingBranch(Repository repository) throws Exception {
    String trackingBranch = new BranchConfig(repository.getConfig(), repository.getBranch()).getTrackingBranch();
    if(trackingBranch == null) {
      throw new TrackingBranchNotFound(repository.getBranch());
    }
    return trackingBranch;
  }


  private FetchRecurseSubmodulesMode readFetchRecurseSubmodulesMode() {
    String submoduleRecurse = RepositoryManagementServiceOperationImpl.FETCH_SUBMODULE_POLICY.get();
    try {
      FetchRecurseSubmodulesMode mode = FetchRecurseSubmodulesMode.valueOf(submoduleRecurse);
     return mode;
    } catch (Exception e) {
      logger.error("Could not parse FetchRecurseMode. - Property: " + submoduleRecurse, e);
    }
    return FetchRecurseSubmodulesMode.NO;
  }

  private void fetch(Git git, Repository repository, GitDataContainer container) throws Exception {
    FetchCommand cmd =  git.fetch();
    getCredentialsMgmt().addCredentialsToCommand(cmd, repository, container.creds);
    cmd.setRecurseSubmodules(readFetchRecurseSubmodulesMode());

    FetchResult result = cmd.call();
    if (logger.isDebugEnabled()) {
      List<String> names = result.getAdvertisedRefs().stream().map(x -> x.getName()).collect(Collectors.toList());
      logger.debug("executed fetch. " + String.join(", ", names));
    }
  }

  private boolean isDeletedFile(String path, GitDataContainer container) {
    if (path == null) { return false; }
    for (DiffEntry diff : container.localDiffs) {
      if (diff.getChangeType() != ChangeType.DELETE) { continue; }
      if (path.equals(diff.getOldPath())) {
        return true;
      }
    }
    return false;
  }

  private void processPushs(Git git, Repository repository, GitDataContainer container, String msg, List<String> filePatterns)
      throws Exception {
    AddCommand add = git.add();
    RmCommand rm = git.rm();
    boolean foundAdd = false;
    boolean foundRm = false;

    if ((filePatterns == null) || (filePatterns.size() < 1)) {
      add.addFilepattern(".");
      foundAdd = true;
    }
    else {
      for (String str : filePatterns) {
        if (isDeletedFile(str, container)) {
          rm.addFilepattern(str);
          foundRm = true;
        }
        else {
          add.addFilepattern(str);
          foundAdd = true;
        }
      }
    }

    if (foundAdd) {
      add.call();
    }
    if (foundRm) {
      rm.call();
    }
    CommitCommand commitCmd = git.commit().setAuthor(container.user, container.mail).setMessage(msg);
    commitCmd.call();

    PushCommand pushCmd = git.push();
    getCredentialsMgmt().addCredentialsToCommand(pushCmd, repository, container.creds);
    pushCmd.call();
    if (logger.isDebugEnabled()) {
      logger.debug("executed push.");
    }
  }


  public static class GitDataContainer {

    private String repository;
    private String localCommitBeforePull;
    private String remoteCommit;
    private List<DiffEntry> localDiffs = new ArrayList<>();
    private List<DiffEntry> remoteDiffs = new ArrayList<>();
    private List<String> conflicts = new ArrayList<>();
    private List<String> revert = new ArrayList<>();
    private List<String> lAddrAddReverts = new ArrayList<>(); //files that were added both locally and remotely
    private List<String> pull = new ArrayList<>();
    private List<String> push = new ArrayList<>();
    private List<PullExec> exec = new ArrayList<>();
    private List<String> warnings = new ArrayList<>();
    private List<String> diffListIds = new ArrayList<>();
    private List<WorkspaceConnectionData> newWorkspaces = new ArrayList<>();
    private XynaRepoCredentials creds; //only used within this class
    private String user;
    private String mail;


    @Override
    public String toString() {
      StringBuilder sb = new StringBuilder();
      List<String> execString = exec.stream().map(x -> x.execType + " - " + x.repoPath).collect(Collectors.toList());
      List<String> localDiffString = localDiffs.stream().map(x -> x.toString()).collect(Collectors.toList());
      List<String> remoteDiffString = remoteDiffs.stream().map(x -> x.toString()).collect(Collectors.toList());
      sb.append("Data for repository: ").append(repository).append("\n");
      appendField(sb, "Ldif", localDiffString);
      appendField(sb, "Rdif", remoteDiffString);
      appendField(sb, "Pull", pull);
      appendField(sb, "Push", push);
      appendField(sb, "Exec", execString);
      appendField(sb, "Conf", conflicts);
      appendField(sb, "Revt", revert);
      appendField(sb, "Lrar", lAddrAddReverts);
      if (!warnings.isEmpty()) {
        appendField(sb, "Warn", warnings);
      }
      if(!diffListIds.isEmpty()) {
        appendField(sb, "DiffLists", diffListIds);
      }
      return sb.toString();
    }

    public boolean containsWarnings() {
      return !warnings.isEmpty();
    }

    private void appendField(StringBuilder sb, String name, List<String> data) {
      sb.append("  ").append(name).append(": ").append(data.size()).append(": ").append(String.join(", ", data)).append("\n");
    }
  }

  private static class PullExec {

    private PullExecType execType;
    private String repoPath;


    public PullExec(PullExecType execType, String repoPath) {
      this.execType = execType;
      this.repoPath = repoPath;
    }

  }

  private enum PullExecType {

    delete, deploy, save;


    public static PullExecType convert(ChangeType type) {
      return type == ChangeType.DELETE ? delete: deploy;
    }
  }

  
  public RepositoryStatus getStatus(String repository) throws Exception {
    ReentrantLock lock = getLock(repository);
    if (lock.tryLock(5, TimeUnit.SECONDS)) {
      try {
        return getStatusLocked(repository);
      } finally {
        lock.unlock();
      }
    } else {
      throw new RuntimeException("Could not aquire lock for " + repository);
    }
  }


  private RepositoryStatus getStatusLocked(String repository) throws Exception {
    RepositoryStatus.Builder builder = new RepositoryStatus.Builder();
    Repository repo = loadRepo(repository);

    try (Git git = new Git(repo)) {
      Status status = git.status().call();
      List<String> untracked = new ArrayList<>(status.getUntracked());
      Collections.sort(untracked);
      List<String> changes = new ArrayList<>(status.getUncommittedChanges());
      Collections.sort(untracked);
      List<String> missing = new ArrayList<>(status.getMissing());
      Collections.sort(untracked);
      builder.untracked(untracked);
      builder.changes(changes);
      builder.missing(missing);
    }
    
    
    return builder.instance();
  }


  private record ObjectToDeploy(String fqn, String fileName) {
  }

  private record ObjectException(PullExecType type, String workspace, String objectName) {
  }

}
