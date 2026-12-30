// The DSM window for the permissions page. DSM itself only opens a page in a new browser tab, so the window is made here.
Ext.ns('SYNO.SDS.PhotoPack.Permissions');

Ext.define('SYNO.SDS.PhotoPack.Permissions.Instance', {
	extend: 'SYNO.SDS.AppInstance',
	appWindowName: 'SYNO.SDS.PhotoPack.Permissions.Window'
});

Ext.define('SYNO.SDS.PhotoPack.Permissions.Window', {
	extend: 'SYNO.SDS.AppWindow',
	constructor: function (config) {
		this.callParent([Ext.apply({
			width: 1000,
			height: 560,
			minWidth: 700,
			minHeight: 400,
			maximizable: true,
			minimizable: true,
			html: '<iframe src="/photopack/permissions" frameborder="0" style="border:0;width:100%;height:100%"></iframe>'
		}, config)]);
	}
});
