package xfmg.tokenmanagement.impl;

import xfmg.tokenmanagement.TokenManagementService;
import xfmg.tokenmanagement.TokenManagementServiceSuperProxy;

public class TokenManagementServiceInstanceOperationImpl extends TokenManagementServiceSuperProxy {

  private static final long serialVersionUID = 1L;

  public TokenManagementServiceInstanceOperationImpl(TokenManagementService instanceVar) {
    super(instanceVar);
  }

  private void writeObject(java.io.ObjectOutputStream stream) throws java.io.IOException {
    stream.defaultWriteObject();
  }

  private void readObject(java.io.ObjectInputStream stream) throws java.io.IOException, ClassNotFoundException {
    stream.defaultReadObject();
  }
}
