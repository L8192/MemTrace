// Electron 下由 preload 注入 window.electronAPI，浏览器模式自动降级
export const isElectron = () => !!window.electronAPI

export async function chooseFolder() {
  if (isElectron()) {
    return await window.electronAPI.openFolderDialog()
  }
  return prompt('请输入文件夹路径（浏览器模式无法弹窗选择）')
}

export async function showInFolder(filePath) {
  if (isElectron()) {
    await window.electronAPI.showInFolder(filePath)
  } else {
    await navigator.clipboard.writeText(filePath)
    alert('路径已复制，可粘贴到资源管理器地址栏')
  }
}
